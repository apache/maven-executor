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
package org.apache.maven.executor;

import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ExecutorRequestTest {

    private static ExecutorRequest.Builder builder() {
        return ExecutorRequest.mavenBuilder().cwd(Paths.get("")).userHomeDirectory(Paths.get(""));
    }

    @Test
    void toBuilderAcceptsFurtherElements() {
        ExecutorRequest request = builder()
                .argument("verify")
                .jvmArgument("-Xmx1g")
                .jvmSystemProperty("a", "1")
                .environmentVariable("A", "1")
                .build();

        ExecutorRequest derived = request.toBuilder()
                .argument("-e")
                .jvmArgument("-Xss1m")
                .jvmSystemProperty("b", "2")
                .environmentVariable("B", "2")
                .build();

        assertEquals(Arrays.asList("verify", "-e"), derived.arguments());
        assertEquals(Arrays.asList("-Xmx1g", "-Xss1m"), derived.jvmArguments().get());
        assertEquals(2, derived.jvmSystemProperties().get().size());
        assertEquals(2, derived.environmentVariables().get().size());
        // the request the builder came from is unchanged
        assertEquals(Collections.singletonList("verify"), request.arguments());
        assertEquals(Collections.singletonList("-Xmx1g"), request.jvmArguments().get());
        assertEquals(
                Collections.singletonMap("a", "1"),
                request.jvmSystemProperties().get());
        assertEquals(
                Collections.singletonMap("A", "1"),
                request.environmentVariables().get());
    }

    @Test
    void elementsCanFollowFixedSizeCollections() {
        ExecutorRequest request = builder()
                .arguments("clean", "verify")
                .argument("-e")
                .jvmArguments(Collections.singletonList("-Xmx1g"))
                .jvmArgument("-Xss1m")
                .jvmSystemProperties(Collections.singletonMap("a", "1"))
                .jvmSystemProperty("b", "2")
                .environmentVariables(Collections.singletonMap("A", "1"))
                .environmentVariable("B", "2")
                .build();

        assertEquals(Arrays.asList("clean", "verify", "-e"), request.arguments());
        assertEquals(Arrays.asList("-Xmx1g", "-Xss1m"), request.jvmArguments().get());
        assertEquals(2, request.jvmSystemProperties().get().size());
        assertEquals(2, request.environmentVariables().get().size());
    }

    @Test
    void builderDoesNotWriteToCallerCollections() {
        List<String> arguments = new ArrayList<>(Collections.singletonList("verify"));
        Map<String, String> properties = new HashMap<>(Collections.singletonMap("a", "1"));

        builder()
                .arguments(arguments)
                .argument("-e")
                .jvmSystemProperties(properties)
                .jvmSystemProperty("b", "2");

        assertEquals(Collections.singletonList("verify"), arguments);
        assertEquals(Collections.singletonMap("a", "1"), properties);
    }
}
