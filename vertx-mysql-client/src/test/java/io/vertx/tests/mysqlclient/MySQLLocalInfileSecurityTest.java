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

package io.vertx.tests.mysqlclient;

import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.ext.unit.TestContext;
import io.vertx.ext.unit.junit.VertxUnitRunner;
import io.vertx.mysqlclient.MySQLConnectOptions;
import io.vertx.mysqlclient.MySQLConnection;
import io.vertx.sqlclient.SqlConnection;
import io.vertx.tests.sqlclient.ProxyServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * A MySQL server can reply to any query with a LOCAL INFILE request naming any file it likes. The client used to
 * stream that file back unconditionally, so a malicious or compromised server, or an attacker intercepting a
 * connection that is not protected with TLS, could read any file the client process can read.
 * <p>
 * These tests put a proxy in front of a real server and inject a forged LOCAL INFILE request. The assertion that
 * matters is that the bytes the client writes afterward do not contain the file content.
 */
@RunWith(VertxUnitRunner.class)
public class MySQLLocalInfileSecurityTest extends MySQLTestBase {

  private static final String SECRET = "TOP-SECRET-CONTENT-THAT-MUST-NEVER-BE-SENT";
  private static final int PROXY_PORT = 18322;

  @Rule
  public TemporaryFolder temporaryFolder = new TemporaryFolder();

  Vertx vertx;
  MySQLConnectOptions options;
  Path secretFile;

  @Before
  public void setup() throws IOException {
    vertx = Vertx.vertx();
    options = new MySQLConnectOptions(MySQLTestBase.options);
    Path secretDirectory = temporaryFolder.newFolder("secrets").toPath().toRealPath();
    secretFile = secretDirectory.resolve("secret.txt");
    Files.write(secretFile, SECRET.getBytes(StandardCharsets.UTF_8));
  }

  @After
  public void teardown(TestContext ctx) {
    vertx.close().onComplete(ctx.asyncAssertSuccess());
  }

  /**
   * A MySQL packet: 3 byte little endian payload length, 1 byte sequence id, then the payload.
   */
  private static Buffer packet(int sequenceId, Buffer payload) {
    return Buffer.buffer()
      .appendByte((byte) (payload.length() & 0xFF))
      .appendByte((byte) ((payload.length() >> 8) & 0xFF))
      .appendByte((byte) ((payload.length() >> 16) & 0xFF))
      .appendByte((byte) sequenceId)
      .appendBuffer(payload);
  }

  /**
   * A forged LOCAL INFILE request, the packet a malicious server would send to make the client read a file.
   */
  private static Buffer localInfileRequest(int sequenceId, String filename) {
    Buffer payload = Buffer.buffer()
      .appendByte((byte) 0xFB)
      .appendString(filename, "UTF-8");
    return packet(sequenceId, payload);
  }

  /**
   * An OK packet, which is what a real server replies with once a local file transfer is over. Note that an empty
   * transfer is answered with an OK packet too, not with an error: the client must fail the query on its own.
   */
  private static Buffer okPacket(int sequenceId) {
    Buffer payload = Buffer.buffer()
      .appendByte((byte) 0x00) // header
      .appendByte((byte) 0x00) // affected rows
      .appendByte((byte) 0x00) // last insert id
      .appendByte((byte) 0x02).appendByte((byte) 0x00)  // server status flags, autocommit
      .appendByte((byte) 0x00).appendByte((byte) 0x00); // warnings
    return packet(sequenceId, payload);
  }

  /**
   * Walk the client output as MySQL packets and tell whether it contains the zero length packet that terminates a
   * local file transfer. Both a refusal and a full transfer end with one, so it marks the end of the client output.
   */
  private static boolean containsTransferTerminator(Buffer captured) {
    int index = 0;
    while (index + 4 <= captured.length()) {
      int payloadLength = (captured.getByte(index) & 0xFF)
        | ((captured.getByte(index + 1) & 0xFF) << 8)
        | ((captured.getByte(index + 2) & 0xFF) << 16);
      if (payloadLength == 0) {
        return true;
      }
      index += 4 + payloadLength;
    }
    return false;
  }

  /**
   * Run a query against a proxy that answers it with a forged LOCAL INFILE request naming {@code requestedFile},
   * capture everything the client writes in reply, and hand the captured bytes to the assertions.
   *
   * @param isInterceptTrigger decides, from a packet the client sends, whether its reply must be forged
   */
  private void testForgedLocalInfileRequest(TestContext ctx,
                                            MySQLConnectOptions connectOptions,
                                            String requestedFile,
                                            Function<SqlConnection, io.vertx.core.Future<?>> query,
                                            Function<Buffer, Boolean> isInterceptTrigger,
                                            java.util.function.BiConsumer<TestContext, Buffer> assertions) {
    io.vertx.ext.unit.Async async = ctx.async();
    AtomicBoolean intercepting = new AtomicBoolean(false);
    AtomicBoolean replied = new AtomicBoolean(false);
    Buffer captured = Buffer.buffer();

    ProxyServer proxy = ProxyServer.create(vertx, MySQLTestBase.options.getPort(), MySQLTestBase.options.getHost());
    proxy.proxyHandler(conn -> {
      conn.clientHandler(buff -> {
        if (intercepting.get()) {
          // Capture what the client writes instead of forwarding it: the real server is out of sync by now
          captured.appendBuffer(buff);
          if (containsTransferTerminator(captured) && replied.compareAndSet(false, true)) {
            // Reply the way a real server would once the transfer is over, so the command can complete
            conn.clientSocket().write(okPacket(3));
          }
        } else {
          if (isInterceptTrigger.apply(buff)) {
            intercepting.set(true);
          }
          conn.serverSocket().write(buff);
        }
      });
      conn.serverHandler(buff -> {
        if (intercepting.get()) {
          // Answer the query with a LOCAL INFILE request, as a malicious server would
          conn.clientSocket().write(localInfileRequest(1, requestedFile));
        } else {
          conn.clientSocket().write(buff);
        }
      });
      conn.connect();
    });

    proxy.listen(PROXY_PORT, "localhost", ctx.asyncAssertSuccess(v -> {
      MySQLConnectOptions proxyOptions = new MySQLConnectOptions(connectOptions)
        .setHost("localhost")
        .setPort(PROXY_PORT);
      MySQLConnection.connect(vertx, proxyOptions).onComplete(ctx.asyncAssertSuccess(conn -> {
        query.apply(conn).onComplete(ar -> {
          /*
            What the client wrote is asserted whatever the outcome of the query, and before the outcome itself:
            the content of the file never reaching the wire is what this test is really about, and asserting it
            only on failure would hide it behind the weaker "the query failed" assertion.
           */
          assertions.accept(ctx, captured);
          ctx.assertTrue(ar.failed(), "The query should fail when the file request is refused");
          conn.close();
          async.complete();
        });
      }));
    }));
  }

  private void assertSecretNotSent(TestContext ctx, Buffer captured) {
    ctx.assertFalse(captured.toString(StandardCharsets.UTF_8).contains(SECRET),
      "The client sent the content of the file the server asked for");
    ctx.assertTrue(containsTransferTerminator(captured),
      "The client should terminate the transfer so the connection stays usable");
  }

  private void assertOnlyTerminatorSent(TestContext ctx, Buffer captured) {
    assertSecretNotSent(ctx, captured);
    ctx.assertEquals(4, captured.length(),
      "The client should only send the zero length terminator, but sent: " + captured.length() + " bytes");
  }

  private static boolean isSimpleQuery(Buffer buff) {
    // COM_QUERY
    return buff.length() > 4 && buff.getByte(4) == 0x03;
  }

  private static boolean isStatementExecute(Buffer buff) {
    // COM_STMT_EXECUTE
    return buff.length() > 4 && buff.getByte(4) == 0x17;
  }

  @Test
  public void testUnsolicitedLocalInfileIsRefused(TestContext ctx) {
    // Default options: the feature is disabled, so no file may be sent whatever the server asks for
    testForgedLocalInfileRequest(ctx, options, secretFile.toString(),
      conn -> conn.query("SELECT 1").execute(),
      MySQLLocalInfileSecurityTest::isSimpleQuery,
      this::assertOnlyTerminatorSent);
  }

  @Test
  public void testLocalInfileOutsideAllowedDirectoryIsRefused(TestContext ctx) throws IOException {
    // The feature is enabled, but for another directory than the one the server asks a file from
    Path allowedDirectory = temporaryFolder.newFolder("allowed").toPath().toRealPath();
    Files.write(allowedDirectory.resolve("data.csv"), "1,2,3".getBytes(StandardCharsets.UTF_8));
    options.setLocalInfileDirectory(allowedDirectory.toString());

    testForgedLocalInfileRequest(ctx, options, secretFile.toString(),
      conn -> conn.query("SELECT 1").execute(),
      MySQLLocalInfileSecurityTest::isSimpleQuery,
      this::assertOnlyTerminatorSent);
  }

  @Test
  public void testPreparedStatementLocalInfileIsRefused(TestContext ctx) throws IOException {
    // Even with the feature enabled for the very directory holding the file, the prepared statement path never sends
    options.setLocalInfileDirectory(secretFile.getParent().toString());

    testForgedLocalInfileRequest(ctx, options, secretFile.toString(),
      conn -> conn.preparedQuery("SELECT 1").execute(),
      MySQLLocalInfileSecurityTest::isStatementExecute,
      (c, captured) -> assertSecretNotSent(c, captured));
  }
}
