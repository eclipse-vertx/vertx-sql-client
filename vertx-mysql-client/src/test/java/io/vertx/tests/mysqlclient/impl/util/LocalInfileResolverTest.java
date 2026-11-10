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

package io.vertx.tests.mysqlclient.impl.util;

import io.vertx.mysqlclient.impl.util.LocalInfileResolver;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.*;

/**
 * Unit tests for the path containment rules applied to the file name a server asks for in a {@code LOCAL INFILE} request.
 */
public class LocalInfileResolverTest {

  @Rule
  public TemporaryFolder temporaryFolder = new TemporaryFolder();

  private Path allowedDirectory;
  private Path outsideDirectory;

  @Before
  public void setup() throws IOException {
    allowedDirectory = temporaryFolder.newFolder("allowed").toPath().toRealPath();
    outsideDirectory = temporaryFolder.newFolder("outside").toPath().toRealPath();
  }

  private Path writeFile(Path directory, String name) throws IOException {
    Path file = directory.resolve(name);
    Files.createDirectories(file.getParent());
    Files.write(file, "data".getBytes());
    return file;
  }

  private void assertRefused(String directory, String filename) {
    try {
      Path resolved = LocalInfileResolver.resolve(directory, filename);
      fail("Expected " + filename + " to be refused but it resolved to " + resolved);
    } catch (IOException expected) {
      assertTrue("Exception message should name the requested file, but was: " + expected.getMessage(),
        expected.getMessage().contains(filename));
    }
  }

  @Test
  public void testNullDirectoryRefusesEverything() throws IOException {
    Path file = writeFile(allowedDirectory, "data.csv");
    assertRefused(null, file.toString());
  }

  @Test
  public void testFileInDirectoryIsAllowed() throws IOException {
    Path file = writeFile(allowedDirectory, "data.csv");
    assertEquals(file, LocalInfileResolver.resolve(allowedDirectory.toString(), file.toString()));
  }

  @Test
  public void testFileInSubDirectoryIsAllowed() throws IOException {
    Path file = writeFile(allowedDirectory, "nested/deeper/data.csv");
    assertEquals(file, LocalInfileResolver.resolve(allowedDirectory.toString(), file.toString()));
  }

  @Test
  public void testFileOutsideDirectoryIsRefused() throws IOException {
    Path file = writeFile(outsideDirectory, "secret");
    assertRefused(allowedDirectory.toString(), file.toString());
  }

  @Test
  public void testParentTraversalIsRefused() throws IOException {
    writeFile(outsideDirectory, "secret");
    String traversal = allowedDirectory.toString() + "/../outside/secret";
    assertRefused(allowedDirectory.toString(), traversal);
  }

  @Test
  public void testSiblingDirectorySharingNamePrefixIsRefused() throws IOException {
    // "/safe-evil/x" must not pass for the directory "/safe": containment is checked on path components
    Path safe = temporaryFolder.newFolder("safe").toPath().toRealPath();
    Path safeEvil = temporaryFolder.newFolder("safe-evil").toPath().toRealPath();
    Path file = writeFile(safeEvil, "x");
    assertTrue(file.toString().startsWith(safe.toString()));
    assertRefused(safe.toString(), file.toString());
  }

  @Test
  public void testSymbolicLinkEscapingDirectoryIsRefused() throws IOException {
    Path target = writeFile(outsideDirectory, "secret");
    Path link = allowedDirectory.resolve("innocent.csv");
    try {
      Files.createSymbolicLink(link, target);
    } catch (UnsupportedOperationException | IOException e) {
      Assume.assumeNoException("Symbolic links are not supported on this filesystem", e);
    }
    assertRefused(allowedDirectory.toString(), link.toString());
  }

  @Test
  public void testSymbolicLinkInsideDirectoryIsAllowed() throws IOException {
    Path target = writeFile(allowedDirectory, "nested/data.csv");
    Path link = allowedDirectory.resolve("link.csv");
    try {
      Files.createSymbolicLink(link, target);
    } catch (UnsupportedOperationException | IOException e) {
      Assume.assumeNoException("Symbolic links are not supported on this filesystem", e);
    }
    assertEquals(target, LocalInfileResolver.resolve(allowedDirectory.toString(), link.toString()));
  }

  @Test
  public void testMissingFileIsRefused() {
    // A missing file used to be sent silently as an empty file
    assertRefused(allowedDirectory.toString(), allowedDirectory.resolve("absent.csv").toString());
  }

  @Test
  public void testDirectoryIsRefused() throws IOException {
    Path directory = allowedDirectory.resolve("nested");
    Files.createDirectories(directory);
    assertRefused(allowedDirectory.toString(), directory.toString());
  }

  @Test
  public void testMissingAllowedDirectoryIsRefused() throws IOException {
    Path file = writeFile(allowedDirectory, "data.csv");
    Path absentDirectory = temporaryFolder.getRoot().toPath().resolve("absent");
    try {
      LocalInfileResolver.resolve(absentDirectory.toString(), file.toString());
      fail("Expected an unresolvable allowed directory to be refused");
    } catch (IOException expected) {
      assertTrue(expected.getMessage().contains(absentDirectory.toString()));
    }
  }
}
