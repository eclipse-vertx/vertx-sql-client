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
import io.vertx.mysqlclient.MySQLAuthOptions;
import io.vertx.mysqlclient.MySQLConnectOptions;
import io.vertx.mysqlclient.MySQLConnection;
import io.vertx.mysqlclient.SslMode;
import io.vertx.mysqlclient.impl.util.CachingSha2Authenticator;
import io.vertx.mysqlclient.impl.util.Native41Authenticator;
import io.vertx.tests.sqlclient.ProxyServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Checks the content of the {@code COM_CHANGE_USER} packet sent on the wire.
 */
@RunWith(VertxUnitRunner.class)
public class MySQLChangeUserTest extends MySQLTestBase {

  private static final int NONCE_LENGTH = 20;
  private static final int COM_CHANGE_USER = 0x11;

  Vertx vertx;

  @Before
  public void setup() {
    vertx = Vertx.vertx();
  }

  @After
  public void teardown(TestContext ctx) {
    vertx.close().onComplete(ctx.asyncAssertSuccess());
  }

  @Test
  public void testChangeUserDoesNotSendPasswordInClearText(TestContext ctx) {
    testChangeUser(ctx, "superuser", "password");
  }

  @Test
  public void testChangeUserWithNonAsciiPassword(TestContext ctx) {
    testChangeUser(ctx, "unicodeuser", "pàsswörd");
  }

  private void testChangeUser(TestContext ctx, String user, String password) {
    AtomicReference<byte[]> nonce = new AtomicReference<>();
    AtomicReference<Buffer> changeUserPacket = new AtomicReference<>();

    ProxyServer proxy = ProxyServer.create(vertx, options.getPort(), options.getHost());
    proxy.proxyHandler(conn -> {
      conn.serverHandler(buff -> {
        if (nonce.get() == null) {
          nonce.set(parseNonce(buff));
        }
        conn.clientSocket().write(buff);
      });
      conn.clientHandler(buff -> {
        if (buff.length() > 4 && buff.getUnsignedByte(4) == COM_CHANGE_USER && changeUserPacket.get() == null) {
          changeUserPacket.set(buff.copy());
        }
        conn.serverSocket().write(buff);
      });
      conn.connect();
    });

    proxy.listen(0, "localhost", ctx.asyncAssertSuccess(v -> {
      MySQLConnectOptions proxyOptions = new MySQLConnectOptions(options)
        .setHost("localhost")
        .setPort(proxy.actualPort())
        .setSslMode(SslMode.DISABLED);
      MySQLConnection.connect(vertx, proxyOptions).onComplete(ctx.asyncAssertSuccess(conn -> {
        MySQLAuthOptions changeUserOptions = new MySQLAuthOptions()
          .setUser(user)
          .setPassword(password)
          .setDatabase("emptyschema");
        conn.changeUser(changeUserOptions).onComplete(ctx.asyncAssertSuccess(v2 -> {
          conn.query("SELECT current_user()").execute().onComplete(ctx.asyncAssertSuccess(res -> {
            ctx.assertEquals(user + "@%", res.iterator().next().getString(0));
            conn.close().onComplete(ctx.asyncAssertSuccess(v3 -> {
              assertAuthResponseIsScrambled(ctx, changeUserPacket.get(), nonce.get(), password);
            }));
          }));
        }));
      }));
    }));
  }

  private void assertAuthResponseIsScrambled(TestContext ctx, Buffer packet, byte[] nonce, String password) {
    ctx.assertNotNull(packet, "The COM_CHANGE_USER packet has not been captured");
    ctx.assertNotNull(nonce, "The initial handshake nonce has not been captured");

    byte[] passwordBytes = password.getBytes(StandardCharsets.UTF_8);

    int idx = 5; // packet header (4 bytes) + command byte
    idx = skipNullTerminatedString(packet, idx); // username
    int authResponseLength = packet.getUnsignedByte(idx++);
    byte[] authResponse = packet.getBytes(idx, idx + authResponseLength);
    idx += authResponseLength;
    idx = skipNullTerminatedString(packet, idx); // database
    idx += 2; // collation
    String authPluginName = readNullTerminatedString(packet, idx);

    // the plugin name is excluded from the check, as it ends with "password" too
    ctx.assertFalse(contains(packet.getBytes(0, idx), passwordBytes), "The password is sent in clear text in the COM_CHANGE_USER packet");

    byte[] expected;
    switch (authPluginName) {
      case "mysql_native_password":
        expected = Native41Authenticator.encode(passwordBytes, nonce);
        break;
      case "caching_sha2_password":
        expected = CachingSha2Authenticator.encode(passwordBytes, nonce);
        break;
      default:
        throw new AssertionError("Unexpected authentication plugin: " + authPluginName);
    }
    ctx.assertTrue(Arrays.equals(expected, authResponse),
      "Expected the auth-response to be scrambled with the handshake nonce but got " + Arrays.toString(authResponse));
  }

  /**
   * Extracts the nonce of a {@code Protocol::Handshake} packet.
   */
  private static byte[] parseNonce(Buffer packet) {
    int idx = 4; // packet header
    idx++; // protocol version
    idx = skipNullTerminatedString(packet, idx); // server version
    idx += 4; // connection id
    byte[] nonce = new byte[NONCE_LENGTH];
    packet.getBytes(idx, idx + 8, nonce, 0);
    idx += 8;
    idx++; // filler
    idx += 2; // capability flags lower bytes
    idx++; // character set
    idx += 2; // status flags
    idx += 2; // capability flags upper bytes
    int lenOfAuthPluginData = packet.getUnsignedByte(idx);
    idx++;
    idx += 10; // reserved
    packet.getBytes(idx, idx + Math.max(NONCE_LENGTH - 8, lenOfAuthPluginData - 9), nonce, 8);
    return nonce;
  }

  private static int skipNullTerminatedString(Buffer buffer, int idx) {
    while (buffer.getByte(idx) != 0) {
      idx++;
    }
    return idx + 1;
  }

  private static String readNullTerminatedString(Buffer buffer, int idx) {
    int end = idx;
    while (buffer.getByte(end) != 0) {
      end++;
    }
    return buffer.getString(idx, end, "UTF-8");
  }

  private static boolean contains(byte[] haystack, byte[] needle) {
    outer:
    for (int i = 0; i <= haystack.length - needle.length; i++) {
      for (int j = 0; j < needle.length; j++) {
        if (haystack[i + j] != needle[j]) {
          continue outer;
        }
      }
      return true;
    }
    return false;
  }
}
