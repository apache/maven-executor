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

import java.io.IOException;
import java.io.InputStream;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class IOToolsTest {

    @Test
    void nullInputStreamChecksBounds() throws IOException {
        InputStream in = IOTools.nullInputStream();
        byte[] buffer = new byte[4];

        assertThrows(IndexOutOfBoundsException.class, () -> in.read(buffer, -1, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> in.read(buffer, 0, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> in.read(buffer, 3, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> in.read(buffer, 0, Integer.MAX_VALUE));
        assertEquals(0, in.read(buffer, 4, 0));
        assertEquals(-1, in.read(buffer, 0, 4));
    }
}
