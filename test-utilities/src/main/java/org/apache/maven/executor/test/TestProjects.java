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
package org.apache.maven.executor.test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static java.util.Objects.requireNonNull;

public final class TestProjects {
    private TestProjects() {}

    public static void createSimpleProject(Path cwd) throws IOException {
        requireNonNull(cwd);

        Files.createDirectories(cwd);
        Path pom = cwd.resolve("pom.xml");
        Path submodulePom = cwd.resolve("submodule").resolve("pom.xml");

        copyResource("simple-project-parent.pom", pom);

        Files.createDirectories(submodulePom.getParent());
        copyResource("simple-project-submodule.pom", submodulePom);
    }

    private static void copyResource(String name, Path target) throws IOException {
        try (InputStream resource = TestProjects.class.getResourceAsStream(name)) {
            if (resource == null) {
                throw new IOException("Resource not found: " + name);
            }
            Files.copy(resource, target);
        }
    }
}
