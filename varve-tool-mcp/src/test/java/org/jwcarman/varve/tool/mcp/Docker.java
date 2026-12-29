/*
 * Copyright © 2026 James Carman
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.jwcarman.varve.tool.mcp;

import org.testcontainers.DockerClientFactory;

/** Whether the tests that run a packaged server can, or had better fail trying. */
final class Docker {

  private Docker() {}

  /** Without Docker they are skipped, except in CI, where a skip would hide that they broke. */
  static boolean expected() {
    return System.getenv("CI") != null || DockerClientFactory.instance().isDockerAvailable();
  }
}
