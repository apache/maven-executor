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
package org.apache.maven.executor.tool;

import org.apache.maven.executor.ExecutorHelper;
import org.apache.maven.executor.ExecutorRequest;
import org.apache.maven.executor.ExecutorResult;

import java.io.PrintWriter;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.spi.ToolProvider;

/**
 * A ToolProvider providing Maven via {@code maven-executor}. It needs to be pointed at existing Maven "installation directory"
 * and supports two modes of executions: embedded (in JVM, in isolated classloader) and forked (forks a subprocess to
 * run Maven). Former is faster, but latter provides full control (presence of JVM arguments or env variables implies
 * forked execution).
 * The Maven installation directory must be discoverable. The Maven home is discovered in order of precedence:
 * <ul>
 *   <li>Specified by {@code -MEX-mavenHome} MEX argument, if present</li>
 *   <li>If it does not exist, the {@code maven.executor.home} Java System Property</li>
 *   <li>If it does not exist, the {@code maven.home} Java System Property</li>
 *   <li>If it does not exist, the {@code MAVEN_HOME"} environment variable</li>
 *   <li>If it does not exist, error code {@code -100} is returned to signal no Maven home could be discovered</li>
 * </ul>
 * Other configurations available:
 * <ul>
 *   <li>The {@code maven.executor.mode} Java System Property; defines {@link org.apache.maven.executor.ExecutorHelper.Mode}, defaults to {@code AUTO}</li>
 * </ul>
 * Supported MEX expressions in arguments (they are removed from rest of arguments, they can be mixed with Maven options):
 * <ul>
 *     <li>{@code -MEX-mavenHome=/maven/installation} the Maven installation directory, to use</li>
 *     <li>{@code -MEX-cmd=mvnup} the command to execute, if it is not {@code mvn} (the default)</li>
 *     <li>{@code -MEX-cwd=/some/path} the CWD to run the execution (the default current CWD as reported by Java)</li>
 *     <li>{@code -MEX-jsp=key=value} to set Jave System Property (multiple arguments may be present)</li>
 *     <li>{@code -MEX-env=ENV_NAME=value} to set environment variable; implies forked execution (multiple arguments may be present)</li>
 *     <li>{@code -MEX-jvm=value} to set JVM arguments; implies forked execution (multiple arguments may be present)</li>
 * </ul>
 * If any other {@code -MEX-} prefixed expression is found in arguments, that is not in the table above or has no
 * {@code =value}, error code {@code -200} is returned, as it is when {@code mavenHome}, {@code cmd} or {@code cwd} is
 * given more than once with different values. {@code -MEX-jsp=key} and {@code -MEX-env=ENV_NAME} without a value set
 * an empty one.
 */
public class MavenToolProvider implements ToolProvider {
    private static final String MEX_PREFIX = "-MEX-";

    @Override
    public String name() {
        return "maven-executor";
    }

    @Override
    public int run(PrintWriter out, PrintWriter err, String... args) {
        ArrayList<String> allArguments = new ArrayList<>(Arrays.asList(args));

        String mavenHome;
        String cmd;
        String cwd;
        try {
            mavenHome = extractMTPSingleArgument(allArguments, "mavenHome").orElse(null);
            cmd = extractMTPSingleArgument(allArguments, "cmd").orElse(null);
            cwd = extractMTPSingleArgument(allArguments, "cwd").orElse(null);
        } catch (IllegalArgumentException e) {
            err.println(e.getMessage());
            return -200;
        }
        Map<String, String> environmentVariables = extractMTPMapArgument(allArguments, "env").orElse(null);
        Map<String, String> jvmSystemProperties = extractMTPMapArgument(allArguments, "jsp").orElse(null);
        List<String> jvmArguments = extractMTPArguments(allArguments, "jvm");

        if (allArguments.stream().anyMatch(s -> s.startsWith(MEX_PREFIX))) {
            err.println("unknown " + MEX_PREFIX + " argument, or one without a value, found");
            return -200;
        }

        if (mavenHome == null) {
            mavenHome = System.getProperty("maven.executor.home");
        }
        if (mavenHome == null) {
            mavenHome = System.getProperty("maven.home");
        }
        if (mavenHome == null) {
            mavenHome = System.getenv("MAVEN_HOME");
        }
        if (mavenHome == null) {
            err.println("maven.home not found");
            return -100;
        }

        ExecutorHelper.Mode mode = ExecutorHelper.Mode.valueOf(
                System.getProperty("maven.executor.mode", ExecutorHelper.Mode.AUTO.name()));
        try (ExecutorHelper helper = ExecutorHelper.forMavenInstallation(ExecutorRequest.getCanonicalPath(Paths.get(mavenHome)), mode)) {
            ExecutorRequest.Builder builder = ExecutorRequest.mavenBuilder();
            if (cmd != null) {
                builder = builder.command(cmd);
            }
            builder = builder.arguments(allArguments);
            if (cwd != null) {
                builder = builder.cwd(Paths.get(cwd));
            }
            if (environmentVariables != null) {
                builder = builder.environmentVariables(environmentVariables);
            }
            if (jvmSystemProperties != null) {
                builder = builder.jvmSystemProperties(jvmSystemProperties);
            }
            if (!jvmArguments.isEmpty()) {
                builder = builder.jvmArguments(jvmArguments);
            }
            ExecutorResult result = helper.execute(builder.build());
            if (!result.stdOutString().orElse("").trim().isEmpty()) {
                out.println(result.stdOutString().orElse(""));
            }
            if (!result.stdErrString().orElse("").trim().isEmpty()) {
                err.println(result.stdErrString().orElse(""));
            }
            return result.exitCode().orElse(result.success() ? 0 : 1);
        }
    }

    /**
     * Returns the value of the {@code -MEX-name=value} argument, if any. Every {@code -MEX-name=value} argument is
     * removed from {@code allArguments}.
     *
     * @throws IllegalArgumentException if the argument is given more than once with different values
     */
    private Optional<String> extractMTPSingleArgument(List<String> allArguments, String name) {
        List<String> values = extractMTPArguments(allArguments, name);
        if (values.stream().distinct().count() > 1) {
            throw new IllegalArgumentException(MEX_PREFIX + name + " given more than once: " + values);
        }
        return values.stream().findFirst();
    }

    /**
     * Returns the {@code -MEX-name=key=value} arguments as a map, in the order given; a later key replaces an
     * earlier one, and {@code -MEX-name=key} maps the key to an empty string. Every such argument is removed from
     * {@code allArguments}. Method never returns empty map, rather empty {@link Optional}.
     */
    private Optional<Map<String, String>> extractMTPMapArgument(List<String> allArguments, String name) {
        Map<String, String> result = new LinkedHashMap<>();
        for (String value : extractMTPArguments(allArguments, name)) {
            int eq = value.indexOf('=');
            if (eq < 0) {
                result.put(value, "");
            } else {
                result.put(value.substring(0, eq), value.substring(eq + 1));
            }
        }
        return result.isEmpty() ? Optional.empty() : Optional.of(result);
    }

    /**
     * Removes every {@code -MEX-name=value} argument from {@code allArguments} and returns the values, in the order
     * given. An argument without {@code =} is left in place, and {@link #run(PrintWriter, PrintWriter, String...)}
     * rejects it.
     */
    private List<String> extractMTPArguments(List<String> allArguments, String name) {
        String prefix = MEX_PREFIX + name + "=";
        List<String> result = new ArrayList<>();
        Iterator<String> li = allArguments.iterator();
        while (li.hasNext()) {
            String argument = li.next();
            if (argument.startsWith(prefix)) {
                li.remove();
                result.add(argument.substring(prefix.length()));
            }
        }
        return result;
    }
}
