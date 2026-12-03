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
package org.apache.maven.executor.forked;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.NoSuchElementException;
import java.util.stream.Stream;

import org.apache.maven.executor.Executor;
import org.apache.maven.executor.ExecutorException;
import org.apache.maven.executor.ExecutorRequest;
import org.apache.maven.executor.ExecutorResult;
import org.apache.maven.executor.support.ProcessBuilderExecutorSupport;

import static java.util.Objects.requireNonNull;
import static org.apache.maven.executor.ExecutorRequest.getCanonicalPath;

/**
 * Forked executor implementation, that spawns a subprocess with Maven from the installation directory. Very costly
 * but provides the best isolation.
 */
public class ForkedMavenExecutor extends ProcessBuilderExecutorSupport implements Executor {
    protected final Path installationDirectory;
    protected final boolean useMavenArgsEnv;

    public ForkedMavenExecutor(Path installationDirectory) {
        this(installationDirectory, false);
    }

    public ForkedMavenExecutor(Path installationDirectory, boolean useMavenArgsEnv) {
        this.installationDirectory = requireNonNull(installationDirectory);
        this.useMavenArgsEnv = useMavenArgsEnv;
    }

    @Override
    public ExecutorResult execute(ExecutorRequest executorRequest) throws ExecutorException {
        requireNonNull(executorRequest);
        if (closed.get()) {
            throw new ExecutorException("Executor is closed");
        }
        validate(executorRequest);

        return doExecute(executorRequest);
    }

    @Override
    public String mavenVersion() throws ExecutorException {
        if (closed.get()) {
            throw new ExecutorException("Executor is closed");
        }
        try {
            Path cwd = Files.createTempDirectory("forked-executor-maven-version");
            try {
                ExecutorResult result = execute(ExecutorRequest.mavenBuilder()
                        .cwd(cwd)
                        .userHomeDirectory(ExecutorRequest.discoverUserHomeDirectory())
                        .arguments(Arrays.asList("--version", "--quiet"))
                        .build());
                int exitCode = result.exitCode().orElseThrow(() -> new NoSuchElementException("No such element"));
                if (exitCode == 0) {
                    String stdout = result.stdOutString().orElse("");
                    if (!stdout.isEmpty()) {
                        return stdout.replace("\n", "").replace("\r", "").trim();
                    }
                    return UNKNOWN_VERSION;
                } else {
                    throw new ExecutorException("Maven version query unexpected exitCode=" + exitCode + "\nLog: "
                            + result.stdOutString().orElse(""));
                }
            } finally {
                deleteQuietly(cwd);
            }
        } catch (IOException e) {
            throw new ExecutorException("Failed to determine maven version", e);
        }
    }

    /**
     * Deletes the directory with anything Maven left in it, such as a log file requested through MAVEN_ARGS. Best
     * effort: a leftover temporary directory must not fail the version query.
     */
    private static void deleteQuietly(Path directory) {
        try (Stream<Path> paths = Files.walk(directory)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    // best effort
                }
            });
        } catch (IOException | UncheckedIOException e) {
            // best effort
        }
    }

    protected void validate(ExecutorRequest executorRequest) throws ExecutorException {}

    protected ExecutorResult doExecute(ExecutorRequest executorRequest) throws ExecutorException {
        ArrayList<String> cmdAndArguments = new ArrayList<>();
        cmdAndArguments.add(installationDirectory
                .resolve("bin")
                .resolve(IS_WINDOWS ? executorRequest.command() + ".cmd" : executorRequest.command())
                .toString());

        String mavenArgsEnv = System.getenv("MAVEN_ARGS");
        if (useMavenArgsEnv && mavenArgsEnv != null && !mavenArgsEnv.isEmpty()) {
            Arrays.stream(mavenArgsEnv.split(" "))
                    .filter(s -> !s.trim().isEmpty())
                    .forEach(cmdAndArguments::add);
        }

        cmdAndArguments.addAll(executorRequest.arguments());

        ArrayList<String> jvmArgs = new ArrayList<>();
        if (!executorRequest.userHomeDirectory().equals(getCanonicalPath(Paths.get(System.getProperty("user.home"))))) {
            jvmArgs.add(quoteWhitespace("-Duser.home=" + executorRequest.userHomeDirectory()));
        }
        if (executorRequest.jvmArguments().isPresent()) {
            jvmArgs.addAll(executorRequest.jvmArguments().get());
        }
        if (executorRequest.jvmSystemProperties().isPresent()) {
            executorRequest
                    .jvmSystemProperties()
                    .get()
                    .forEach((k, v) -> jvmArgs.add(quoteWhitespace("-D" + k + "=" + v)));
        }

        HashMap<String, String> env = new HashMap<>();
        if (executorRequest.environmentVariables().isPresent()) {
            env.putAll(executorRequest.environmentVariables().get());
        }
        if (!jvmArgs.isEmpty()) {
            String mavenOpts = env.getOrDefault("MAVEN_OPTS", "");
            if (!mavenOpts.isEmpty()) {
                mavenOpts += " ";
            }
            mavenOpts += String.join(" ", jvmArgs);
            env.put("MAVEN_OPTS", mavenOpts);
        }
        env.remove("MAVEN_ARGS"); // we already used it if configured to do so

        if (executorRequest.skipMavenRc()) {
            env.put("MAVEN_SKIP_RC", "true");
        }

        ProcessBuilder pb =
                new ProcessBuilder().directory(executorRequest.cwd().toFile()).command(cmdAndArguments);
        // we already used it if configured to do so
        // ProcessBuilder copy system env during initialize
        pb.environment().remove("MAVEN_ARGS");

        if (!env.isEmpty()) {
            pb.environment().putAll(env);
        }
        return doExecuteProcess(executorRequest, pb);
    }

    /**
     * Wraps a MAVEN_OPTS token that contains whitespace in double quotes. The quotes are honored by {@code mvn.cmd}
     * (the Java launcher parses the command line) and by the Maven 4 {@code mvn} script (which evaluates MAVEN_OPTS);
     * the Maven 3 {@code mvn} script only word-splits MAVEN_OPTS, so there a token cannot contain whitespace at all.
     * Characters that a shell treats specially ({@code $}, backticks, {@code "}) are not escaped: the Maven 4 script
     * interprets them when it evaluates MAVEN_OPTS.
     */
    private static String quoteWhitespace(String token) {
        for (int i = 0; i < token.length(); i++) {
            if (Character.isWhitespace(token.charAt(i))) {
                return "\"" + token + "\"";
            }
        }
        return token;
    }
}
