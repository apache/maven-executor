/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.maven.executor.embedded;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.logging.Handler;
import java.util.logging.Logger;
import java.util.stream.Stream;

import org.apache.maven.executor.Executor;
import org.apache.maven.executor.ExecutorException;
import org.apache.maven.executor.ExecutorRequest;
import org.apache.maven.executor.ExecutorResult;
import org.apache.maven.executor.support.SimpleExecutionResult;

import static java.util.Objects.requireNonNull;

/**
 * Embedded executor implementation, that invokes Maven from installation directory within this same JVM but in isolated
 * classloader. This class supports Maven 4.x and Maven 3.x as well. The ClassWorld of Maven is kept in memory as
 * long as instance of this class is not closed. Subsequent execution requests over same installation home are cached.
 */
public class EmbeddedMavenExecutor implements Executor {
    /**
     * Maven4 supports multiple commands from same installation directory.
     */
    protected static final Map<String, String> MVN4_MAIN_CLASSES;

    static {
        Map<String, String> mvn4MavenClasses = new HashMap<>();
        mvn4MavenClasses.put("mvn", "org.apache.maven.cling.MavenCling");
        mvn4MavenClasses.put("mvnenc", "org.apache.maven.cling.MavenEncCling");
        mvn4MavenClasses.put("mvnsh", "org.apache.maven.cling.MavenShellCling");
        MVN4_MAIN_CLASSES = Collections.unmodifiableMap(mvn4MavenClasses);
    }

    /**
     * Context holds things loaded up from given Maven Installation Directory.
     */
    protected static class Context {
        private final URLClassLoader bootClassLoader;
        private final String version;
        private final Object classWorld;
        private final Set<String> originalClassRealmIds;
        private final ClassLoader tccl;
        private final Map<String, Function<ExecutorRequest, ExecutorResult>> commands; // the commands
        private final Collection<Object> keepAlive; // refs things to make sure no GC takes it away

        protected Context(
                URLClassLoader bootClassLoader,
                String version,
                Object classWorld,
                Set<String> originalClassRealmIds,
                ClassLoader tccl,
                Map<String, Function<ExecutorRequest, ExecutorResult>> commands,
                Collection<Object> keepAlive) {
            this.bootClassLoader = bootClassLoader;
            this.version = version;
            this.classWorld = classWorld;
            this.originalClassRealmIds = originalClassRealmIds;
            this.tccl = tccl;
            this.commands = commands;
            this.keepAlive = keepAlive;
        }
    }

    protected final Path installationDirectory;
    protected final boolean useMavenArgsEnv;
    protected final AtomicBoolean closed;
    protected final InputStream originalStdin;
    protected final PrintStream originalStdout;
    protected final PrintStream originalStderr;

    /**
     * @deprecated Retained for subclasses that use the constructor-time snapshot. Each operation restores its own
     *     snapshot of the caller's properties.
     */
    @Deprecated
    protected final Properties originalProperties;

    protected final ClassLoader originalClassLoader;
    protected final Map<Path, Context> contextMap;

    public EmbeddedMavenExecutor(Path installationDirectory) {
        this(installationDirectory, false);
    }

    public EmbeddedMavenExecutor(Path installationDirectory, boolean useMavenArgsEnv) {
        this.installationDirectory = requireNonNull(installationDirectory);
        this.useMavenArgsEnv = useMavenArgsEnv;
        this.closed = new AtomicBoolean(false);
        this.originalStdin = System.in;
        this.originalStdout = System.out;
        this.originalStderr = System.err;
        this.originalClassLoader = Thread.currentThread().getContextClassLoader();
        this.originalProperties = new Properties();
        this.originalProperties.putAll(System.getProperties());
        this.contextMap = new ConcurrentHashMap<>(); // lazily created Context
    }

    @Override
    public ExecutorResult execute(ExecutorRequest executorRequest) throws ExecutorException {
        requireNonNull(executorRequest);
        if (closed.get()) {
            throw new ExecutorException("Executor is closed");
        }
        Properties propertiesAtStart = new Properties();
        propertiesAtStart.putAll(System.getProperties());
        validate(executorRequest);
        String command = executorRequest.command();
        Context context = contextMap.computeIfAbsent(
                installationDirectory, k -> doCreate(installationDirectory, executorRequest));
        Function<ExecutorRequest, ExecutorResult> exec = context.commands.get(command);
        if (exec == null) {
            throw new IllegalArgumentException(
                    "Unknown command: '" + command + "' for '" + installationDirectory + "'");
        }

        Handler[] rootLoggerHandlers = Logger.getLogger("").getHandlers();
        Thread.currentThread().setContextClassLoader(context.tccl);
        try {
            return exec.apply(executorRequest);
        } catch (Exception e) {
            throw new ExecutorException("Failed to execute", e);
        } finally {
            try {
                disposeRuntimeCreatedRealms(context);
            } finally {
                System.setIn(originalStdin);
                System.setOut(originalStdout);
                System.setErr(originalStderr);
                Thread.currentThread().setContextClassLoader(originalClassLoader);
                System.setProperties(propertiesAtStart);
                restoreRootLoggerHandlers(rootLoggerHandlers);
            }
        }
    }

    /**
     * Maven 4 replaces the handlers of the {@code java.util.logging} root logger with jul-to-slf4j's
     * {@code SLF4JBridgeHandler}, whose classes come from Maven's realm: left in place, it breaks every later
     * {@code java.util.logging} record of this JVM once the realm is closed. Puts back the handlers the root logger had
     * before the execution.
     */
    private static void restoreRootLoggerHandlers(Handler[] handlers) {
        Logger root = Logger.getLogger("");
        for (Handler handler : root.getHandlers()) {
            root.removeHandler(handler);
        }
        for (Handler handler : handlers) {
            root.addHandler(handler);
        }
    }

    @Override
    public String mavenVersion() throws ExecutorException {
        if (closed.get()) {
            throw new ExecutorException("Executor is closed");
        }
        Context context = contextMap.computeIfAbsent(
                installationDirectory,
                k -> doCreate(
                        installationDirectory,
                        ExecutorRequest.mavenBuilder()
                                .userHomeDirectory(ExecutorRequest.discoverUserHomeDirectory())
                                .build()));
        return context.version;
    }

    /**
     * Unloads dynamically loaded things, like extensions created realms. Makes sure we go back to "initial state".
     */
    protected void disposeRuntimeCreatedRealms(Context context) {
        try {
            Method getRealms = context.classWorld.getClass().getMethod("getRealms");
            Method disposeRealm = context.classWorld.getClass().getMethod("disposeRealm", String.class);
            List<Object> realms = (List<Object>) getRealms.invoke(context.classWorld);
            for (Object realm : realms) {
                String realmId = (String) realm.getClass().getMethod("getId").invoke(realm);
                if (!context.originalClassRealmIds.contains(realmId)) {
                    disposeRealm.invoke(context.classWorld, realmId);
                }
            }
        } catch (Exception e) {
            throw new ExecutorException("Failed to dispose runtime created realms", e);
        }
    }

    @SuppressWarnings("checkstyle:MethodLength")
    protected Context doCreate(Path mavenHome, ExecutorRequest executorRequest) {
        if (!Files.isDirectory(mavenHome)) {
            throw new IllegalArgumentException("Installation directory must point to existing directory: " + mavenHome);
        }
        if (!MVN4_MAIN_CLASSES.containsKey(executorRequest.command())) {
            throw new IllegalArgumentException(
                    getClass().getSimpleName() + " does not support command " + executorRequest.command());
        }
        if (executorRequest.environmentVariables().isPresent()) {
            throw new IllegalArgumentException(getClass().getSimpleName() + " does not support environment variables: "
                    + executorRequest.environmentVariables().get());
        }
        if (executorRequest.jvmArguments().isPresent()) {
            throw new IllegalArgumentException(getClass().getSimpleName() + " does not support jvmArguments: "
                    + executorRequest.jvmArguments().get());
        }
        Path boot = mavenHome.resolve("boot");
        Path m2conf = mavenHome.resolve("bin/m2.conf");
        if (!Files.isDirectory(boot) || !Files.isRegularFile(m2conf)) {
            throw new IllegalArgumentException(
                    "Installation directory does not point to Maven installation: " + mavenHome);
        }

        ArrayList<String> mavenArgs = new ArrayList<>();
        String mavenArgsEnv = mavenArgsEnv();
        if (useMavenArgsEnv && mavenArgsEnv != null && !mavenArgsEnv.isEmpty()) {
            Arrays.stream(mavenArgsEnv.split(" "))
                    .filter(s -> !s.trim().isEmpty())
                    .forEach(mavenArgs::add);
        }

        Properties propertiesAtStart = new Properties();
        propertiesAtStart.putAll(System.getProperties());
        try {
            Properties properties = prepareProperties(executorRequest);
            // set ahead of time, if the mavenHome points to Maven4, as ClassWorld Launcher needs this property
            properties.setProperty(
                    "maven.mainClass", requireNonNull(MVN4_MAIN_CLASSES.get(ExecutorRequest.MVN), "mainClass"));
            System.setProperties(properties);
            URLClassLoader bootClassLoader = createMavenBootClassLoader(boot, Collections.emptyList());
            Thread.currentThread().setContextClassLoader(bootClassLoader);
            try {
                Class<?> launcherClass = bootClassLoader.loadClass("org.codehaus.plexus.classworlds.launcher.Launcher");
                Object launcher = launcherClass.getDeclaredConstructor().newInstance();
                Method configure = launcherClass.getMethod("configure", InputStream.class);
                try (InputStream inputStream = Files.newInputStream(m2conf)) {
                    configure.invoke(launcher, inputStream);
                }
                Object classWorld = launcherClass.getMethod("getWorld").invoke(launcher);
                Set<String> originalClassRealmIds = new HashSet<>();

                // collect pre-created (in m2.conf) class realms as "original ones"; the rest are created at runtime
                Method getRealms = classWorld.getClass().getMethod("getRealms");
                List<Object> realms = (List<Object>) getRealms.invoke(classWorld);
                for (Object realm : realms) {
                    Method realmGetId = realm.getClass().getMethod("getId");
                    originalClassRealmIds.add((String) realmGetId.invoke(realm));
                }

                Class<?> cliClass =
                        (Class<?>) launcherClass.getMethod("getMainClass").invoke(launcher);
                String version = getMavenVersion(cliClass);
                Map<String, Function<ExecutorRequest, ExecutorResult>> commands = new HashMap<>();
                ArrayList<Object> keepAlive = new ArrayList<>();

                if (version.startsWith("3.")) {
                    // 3.x
                    if (!ExecutorRequest.MVN.equals(executorRequest.command())) {
                        throw new IllegalArgumentException(getClass().getSimpleName()
                                + " w/ mvn3 does not support command " + executorRequest.command());
                    }
                    // 3.9.x
                    mayAddToKeepAlive(keepAlive, cliClass, "org.fusesource.jansi.internal.JansiLoader");
                    // 3.10.x
                    mayAddToKeepAlive(keepAlive, cliClass, "org.jline.nativ.JLineNativeLoader");

                    Constructor<?> newMavenCli = cliClass.getConstructor(classWorld.getClass());
                    Object mavenCli = newMavenCli.newInstance(classWorld);
                    Class<?>[] parameterTypes = {String[].class, String.class, PrintStream.class, PrintStream.class};
                    Method doMain = cliClass.getMethod("doMain", parameterTypes);
                    commands.put(ExecutorRequest.MVN, r -> {
                        OutputStream out;
                        OutputStream err;
                        if (r.grabOutputAsString()) {
                            out = new ByteArrayOutputStream();
                            err = new ByteArrayOutputStream();
                        } else {
                            out = r.stdOut().orElse(null);
                            err = r.stdErr().orElse(null);
                        }
                        System.setProperties(prepareProperties(r));
                        try {
                            ArrayList<String> args = new ArrayList<>(mavenArgs);
                            args.addAll(r.arguments());
                            PrintStream stdout = out == null ? null : new PrintStream(out, true);
                            PrintStream stderr = err == null ? null : new PrintStream(err, true);
                            int exitCode = (int) doMain.invoke(mavenCli, new Object[] {
                                args.toArray(new String[0]), r.cwd().toString(), stdout, stderr
                            });
                            if (r.grabOutputAsString()) {
                                return new SimpleExecutionResult(
                                        r, exitCode == 0, exitCode, toString(out), toString(err));
                            } else {
                                return new SimpleExecutionResult(r, exitCode == 0, exitCode, null, null);
                            }
                        } catch (Exception e) {
                            throw new ExecutorException("Failed to execute", e);
                        }
                    });
                } else {
                    // assume 4.x
                    mayAddToKeepAlive(keepAlive, cliClass, "org.jline.nativ.JLineNativeLoader");
                    for (Map.Entry<String, String> cmdEntry : MVN4_MAIN_CLASSES.entrySet()) {
                        Class<?> cmdClass = cliClass.getClassLoader().loadClass(cmdEntry.getValue());
                        Method mainMethod = cmdClass.getMethod(
                                "main",
                                String[].class,
                                classWorld.getClass(),
                                InputStream.class,
                                OutputStream.class,
                                OutputStream.class);
                        commands.put(cmdEntry.getKey(), r -> {
                            InputStream in = r.stdIn().orElse(null);
                            OutputStream out;
                            OutputStream err;
                            if (r.grabOutputAsString()) {
                                out = new ByteArrayOutputStream();
                                err = new ByteArrayOutputStream();
                            } else {
                                out = r.stdOut().orElse(null);
                                err = r.stdErr().orElse(null);
                            }
                            System.setProperties(prepareProperties(r));
                            try {
                                ArrayList<String> args = new ArrayList<>(mavenArgs);
                                args.addAll(r.arguments());
                                int exitCode = (int)
                                        mainMethod.invoke(null, args.toArray(new String[0]), classWorld, in, out, err);
                                if (r.grabOutputAsString()) {
                                    return new SimpleExecutionResult(
                                            r, exitCode == 0, exitCode, toString(out), toString(err));
                                } else {
                                    return new SimpleExecutionResult(r, exitCode == 0, exitCode, null, null);
                                }
                            } catch (Exception e) {
                                throw new ExecutorException("Failed to execute", e);
                            }
                        });
                    }
                }

                return new Context(
                        bootClassLoader,
                        version,
                        classWorld,
                        originalClassRealmIds,
                        cliClass.getClassLoader(),
                        commands,
                        keepAlive);
            } catch (Exception e) {
                throw new ExecutorException("Failed to create executor", e);
            } finally {
                Thread.currentThread().setContextClassLoader(originalClassLoader);
            }
        } finally {
            System.setProperties(propertiesAtStart);
        }
    }

    private String toString(OutputStream outputStream) {
        if (outputStream instanceof ByteArrayOutputStream) {
            return outputStream.toString();
        } else {
            return null;
        }
    }

    private boolean mayAddToKeepAlive(List<Object> keepAlive, Class<?> cliClass, String className) {
        try {
            keepAlive.add(cliClass.getClassLoader().loadClass(className));
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    protected Properties prepareProperties(ExecutorRequest request) {
        System.setProperties(null); // this "inits" them!

        Properties properties = new Properties();
        properties.putAll(System.getProperties()); // get mandatory/expected init-ed above

        properties.setProperty("user.dir", request.cwd().toString());
        properties.setProperty("user.home", request.userHomeDirectory().toString());

        Path mavenHome = this.installationDirectory;
        properties.setProperty("maven.home", mavenHome.toString());
        properties.setProperty(
                "maven.multiModuleProjectDirectory", request.cwd().toString());

        // Maven 3.x
        properties.setProperty(
                "library.jansi.path", mavenHome.resolve("lib/jansi-native").toString());

        // Maven 4.x
        properties.setProperty(
                "library.jline.path", mavenHome.resolve("lib/jline-native").toString());

        if (request.jvmSystemProperties().isPresent()) {
            properties.putAll(request.jvmSystemProperties().get());
        }

        return properties;
    }

    @Override
    public void close() throws ExecutorException {
        if (closed.compareAndSet(false, true)) {
            Properties propertiesAtStart = new Properties();
            propertiesAtStart.putAll(System.getProperties());
            try {
                Context context = contextMap.get(installationDirectory);
                if (context != null) {
                    try {
                        doClose(context);
                    } catch (Exception e) {
                        throw new ExecutorException(e);
                    }
                }
            } finally {
                System.setProperties(propertiesAtStart);
            }
        }
    }

    protected void doClose(Context context) throws ExecutorException {
        Thread.currentThread().setContextClassLoader(context.bootClassLoader);
        try {
            try {
                ((Closeable) context.classWorld).close();
            } finally {
                context.bootClassLoader.close();
            }
        } catch (Exception e) {
            throw new ExecutorException("Failed to close cleanly", e);
        } finally {
            Thread.currentThread().setContextClassLoader(originalClassLoader);
        }
    }

    protected void validate(ExecutorRequest executorRequest) throws ExecutorException {}

    /**
     * Returns the value of the {@code MAVEN_ARGS} environment variable, or {@code null} if not set. The tokens are
     * passed to Maven in the order they appear, ahead of the request arguments, when {@code useMavenArgsEnv} is set.
     */
    protected String mavenArgsEnv() {
        return System.getenv("MAVEN_ARGS");
    }

    protected URLClassLoader createMavenBootClassLoader(Path boot, List<URL> extraClasspath) {
        ArrayList<URL> urls = new ArrayList<>(extraClasspath);
        try (Stream<Path> stream = Files.list(boot)) {
            stream.filter(Files::isRegularFile)
                    .filter(p -> p.toString().endsWith(".jar"))
                    .forEach(f -> {
                        try {
                            urls.add(f.toUri().toURL());
                        } catch (MalformedURLException e) {
                            throw new ExecutorException("Failed to build classpath: " + f, e);
                        }
                    });
        } catch (IOException e) {
            throw new ExecutorException("Failed to build classpath: " + e, e);
        }
        if (urls.isEmpty()) {
            throw new IllegalArgumentException("Invalid Maven home directory; boot is empty");
        }
        return new URLClassLoader(
                urls.toArray(new URL[0]), ClassLoader.getSystemClassLoader().getParent());
    }

    protected String getMavenVersion(Class<?> clazz) throws IOException {
        Properties props = new Properties();
        try (InputStream is = clazz.getResourceAsStream("/META-INF/maven/org.apache.maven/maven-core/pom.properties")) {
            if (is != null) {
                props.load(is);
            }
            String version = props.getProperty("version");
            if (version != null) {
                return version;
            }
            return UNKNOWN_VERSION;
        }
    }
}
