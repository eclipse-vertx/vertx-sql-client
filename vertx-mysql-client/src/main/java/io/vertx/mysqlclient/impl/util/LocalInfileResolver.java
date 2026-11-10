/*
 * Copyright (c) 2011-2026 Contributors to the Eclipse Foundation
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0, or the Apache License, Version 2.0
 * which is available at https://www.apache.org/licenses/LICENSE-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0 OR Apache-2.0
 */

package io.vertx.mysqlclient.impl.util;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Resolves the file name a MySQL server asks for in a {@code LOCAL INFILE} request against the directory
 * the application allowed with {@code MySQLConnectOptions#setLocalInfileDirectory(String)}.
 *
 * <p>The server chooses the file name, so it must never be trusted: a malicious or compromised server can
 * reply with a {@code LOCAL INFILE} request to any query. A file is sent only when it resolves to a regular
 * file located under the configured directory.
 */
public final class LocalInfileResolver {

  private LocalInfileResolver() {
    // utility class
  }

  /**
   * Resolve a server supplied file name against the configured directory.
   *
   * <p>Both the directory and the file name are resolved to their real path first, so {@code .}, {@code ..}
   * and symbolic links cannot be used to escape the directory. The containment check is performed on path
   * components, so a sibling directory sharing a name prefix, such as {@code /safe-evil} for {@code /safe},
   * is rejected.
   *
   * @param directory the directory local files may be read from, {@code null} when the feature is disabled
   * @param filename  the file name the server asked for
   * @return the resolved real path of the file to send
   * @throws IOException if the feature is disabled, or the file cannot be resolved, or it is not a regular
   *                     file located under {@code directory}
   */
  public static Path resolve(String directory, String filename) throws IOException {
    if (directory == null) {
      throw new IOException("The server requested the local file " + filename + " but LOCAL INFILE is disabled."
        + " Set MySQLConnectOptions#setLocalInfileDirectory to the directory local files may be read from.");
    }
    Path safeDirectory;
    try {
      safeDirectory = Paths.get(directory).toRealPath();
    } catch (InvalidPathException | IOException e) {
      throw new IOException("The configured LOCAL INFILE directory " + directory + " cannot be resolved", e);
    }
    if (!Files.isDirectory(safeDirectory)) {
      throw new IOException("The configured LOCAL INFILE directory " + directory + " is not a directory");
    }
    Path file;
    try {
      file = Paths.get(filename).toRealPath();
    } catch (InvalidPathException | IOException e) {
      // Do not expose any resolved path here, the file may well be outside the allowed directory
      throw new IOException("The server requested the local file " + filename + " which cannot be resolved", e);
    }
    if (!file.startsWith(safeDirectory)) {
      throw new IOException("The server requested the local file " + filename
        + " which is outside the configured LOCAL INFILE directory " + directory);
    }
    if (!Files.isRegularFile(file)) {
      throw new IOException("The server requested the local file " + filename + " which is not a regular file");
    }
    return file;
  }
}
