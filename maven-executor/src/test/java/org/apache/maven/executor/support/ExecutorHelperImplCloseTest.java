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
package org.apache.maven.executor.support;

import java.nio.file.Paths;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.maven.executor.ExecutorException;
import org.apache.maven.executor.ExecutorHelper;
import org.apache.maven.executor.embedded.EmbeddedMavenExecutor;
import org.apache.maven.executor.forked.ForkedMavenExecutor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExecutorHelperImplCloseTest {

    @Test
    void closesEveryExecutorWhenOneThrowsRuntimeException() {
        AtomicInteger closeCalls = new AtomicInteger();
        EmbeddedMavenExecutor embedded = new EmbeddedMavenExecutor(Paths.get("")) {
            @Override
            public void close() {
                closeCalls.incrementAndGet();
                throw new IllegalStateException("embedded");
            }
        };
        ForkedMavenExecutor forked = new ForkedMavenExecutor(Paths.get("")) {
            @Override
            public void close() {
                closeCalls.incrementAndGet();
                throw new IllegalStateException("forked");
            }
        };
        ExecutorHelperImpl helper = new ExecutorHelperImpl(ExecutorHelper.Mode.AUTO, embedded, forked, true);

        ExecutorException e = assertThrows(ExecutorException.class, helper::close);

        assertEquals(2, closeCalls.get());
        assertEquals(2, e.getSuppressed().length);
    }
}
