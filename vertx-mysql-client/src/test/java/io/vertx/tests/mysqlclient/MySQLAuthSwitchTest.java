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

import io.vertx.core.Future;
import io.vertx.core.Promise;
import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.net.NetServer;
import io.vertx.core.net.NetSocket;
import io.vertx.core.net.SocketAddress;
import io.vertx.ext.unit.Async;
import io.vertx.ext.unit.TestContext;
import io.vertx.ext.unit.junit.VertxUnitRunner;
import io.vertx.mysqlclient.*;
import io.vertx.mysqlclient.impl.util.CachingSha2Authenticator;
import io.vertx.mysqlclient.impl.util.Native41Authenticator;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;

import javax.crypto.Cipher;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.Assume.assumeTrue;

/**
 * A server that answers with an AuthSwitchRequest, the plugin data that follows the plugin name depends on the plugin:
 * {@code mysql_clear_password} does not use a nonce so the data is empty or ignored, while the other plugins expect a
 * nonce. A real MySQL server does not switch to {@code mysql_clear_password} without an external authentication
 * plugin, hence the fake server.
 * <p>
 * The client sends the password in clear text only over a secure connection, for which the tests use a Unix domain
 * socket, or when {@code allowCleartextPassword} is set or {@code mysql_clear_password} has been selected in the
 * connect options.
 * <p>
 * The server can also request the {@code caching_sha2_password} full authentication, in which the client encrypts the
 * password scrambled with the nonce of the AuthSwitchRequest using the RSA public key of the server.
 */
@RunWith(VertxUnitRunner.class)
public class MySQLAuthSwitchTest {

  private static final int COM_QUIT = 0x01;
  private static final int CLIENT_PROTOCOL_41 = 0x0200;
  private static final int CLIENT_SECURE_CONNECTION = 0x8000;
  private static final int CLIENT_PLUGIN_AUTH = 0x00080000;
  private static final int AUTH_MORE_DATA = 0x01;
  private static final int PUBLIC_KEY_REQUEST = 0x02;
  private static final int FULL_AUTHENTICATION = 0x04;
  private static final byte[] NONCE = "0123456789abcdefghij".getBytes(StandardCharsets.UTF_8);

  @Rule
  public TemporaryFolder temporaryFolder = new TemporaryFolder();

  private Vertx vertx;
  private NetServer server;
  private final List<Buffer> requests = new CopyOnWriteArrayList<>();
  private final List<Buffer> authSwitchResponses = new CopyOnWriteArrayList<>();
  private final List<Buffer> encryptedPasswords = new CopyOnWriteArrayList<>();
  private final Promise<Void> clientDisconnected = Promise.promise();
  private volatile String handshakePlugin = "mysql_native_password";
  private volatile String switchPlugin = "mysql_clear_password";
  private volatile byte[] switchPluginData = new byte[0];
  private volatile KeyPair fullAuthenticationKeyPair;

  @Before
  public void setup(TestContext ctx) {
    vertx = Vertx.vertx();
    server = vertx.createNetServer().connectHandler(this::handleConnection);
    server.listen(0, "localhost").onComplete(ctx.asyncAssertSuccess());
  }

  @After
  public void tearDown(TestContext ctx) {
    vertx.close().onComplete(ctx.asyncAssertSuccess());
  }

  @Test
  public void testConnect(TestContext ctx) {
    connect(clearPasswordSelected()).onComplete(ctx.asyncAssertSuccess(conn -> {
      ctx.assertEquals(1, authSwitchResponses.size());
      assertClearPassword(ctx, authSwitchResponses.get(0), "secret");
      conn.close().onComplete(ctx.asyncAssertSuccess());
    }));
  }

  @Test
  public void testConnectWithPluginData(TestContext ctx) {
    switchPluginData = "plugin data".getBytes(StandardCharsets.UTF_8);
    connect(clearPasswordSelected()).onComplete(ctx.asyncAssertSuccess(conn -> {
      ctx.assertEquals(1, authSwitchResponses.size());
      assertClearPassword(ctx, authSwitchResponses.get(0), "secret");
      conn.close().onComplete(ctx.asyncAssertSuccess());
    }));
  }

  @Test
  public void testChangeUser(TestContext ctx) {
    connect(clearPasswordSelected()).onComplete(ctx.asyncAssertSuccess(conn -> {
      conn.changeUser(otherUser()).onComplete(ctx.asyncAssertSuccess(v -> {
        ctx.assertEquals(2, authSwitchResponses.size());
        assertClearPassword(ctx, authSwitchResponses.get(1), "other-secret");
        conn.close().onComplete(ctx.asyncAssertSuccess());
      }));
    }));
  }

  @Test
  public void testChangeUserWithPluginData(TestContext ctx) {
    switchPluginData = "plugin data".getBytes(StandardCharsets.UTF_8);
    connect(clearPasswordSelected()).onComplete(ctx.asyncAssertSuccess(conn -> {
      conn.changeUser(otherUser()).onComplete(ctx.asyncAssertSuccess(v -> {
        ctx.assertEquals(2, authSwitchResponses.size());
        assertClearPassword(ctx, authSwitchResponses.get(1), "other-secret");
        conn.close().onComplete(ctx.asyncAssertSuccess());
      }));
    }));
  }

  @Test
  public void testConnectOverDomainSocket(TestContext ctx) {
    connectOverDomainSocket().onComplete(ctx.asyncAssertSuccess(conn -> {
      ctx.assertEquals(1, authSwitchResponses.size());
      assertClearPassword(ctx, authSwitchResponses.get(0), "secret");
      conn.close().onComplete(ctx.asyncAssertSuccess());
    }));
  }

  @Test
  public void testChangeUserOverDomainSocket(TestContext ctx) {
    connectOverDomainSocket().onComplete(ctx.asyncAssertSuccess(conn -> {
      conn.changeUser(otherUser()).onComplete(ctx.asyncAssertSuccess(v -> {
        ctx.assertEquals(2, authSwitchResponses.size());
        assertClearPassword(ctx, authSwitchResponses.get(1), "other-secret");
        conn.close().onComplete(ctx.asyncAssertSuccess());
      }));
    }));
  }

  @Test
  public void testConnectOverInsecureConnection(TestContext ctx) {
    connect().onComplete(ctx.asyncAssertFailure(failure -> assertInsecureConnection(ctx, failure)));
    clientDisconnected.future().onComplete(ctx.asyncAssertSuccess(v -> {
      ctx.assertEquals(1, requests.size());
      ctx.assertTrue(authSwitchResponses.isEmpty());
    }));
  }

  @Test
  public void testChangeUserOverInsecureConnection(TestContext ctx) {
    switchPlugin = "mysql_native_password";
    switchPluginData = nonceData();
    connect().onComplete(ctx.asyncAssertSuccess(conn -> {
      switchPlugin = "mysql_clear_password";
      switchPluginData = new byte[0];
      conn.changeUser(otherUser()).onComplete(ctx.asyncAssertFailure(failure -> assertInsecureConnection(ctx, failure)));
    }));
    clientDisconnected.future().onComplete(ctx.asyncAssertSuccess(v -> {
      ctx.assertEquals(2, requests.size());
      ctx.assertEquals(1, authSwitchResponses.size());
    }));
  }

  @Test
  public void testServerDefaultPluginOverInsecureConnection(TestContext ctx) {
    handshakePlugin = "mysql_clear_password";
    connect().onComplete(ctx.asyncAssertFailure(failure -> assertInsecureConnection(ctx, failure)));
    clientDisconnected.future().onComplete(ctx.asyncAssertSuccess(v -> {
      ctx.assertTrue(requests.isEmpty());
    }));
  }

  @Test
  public void testConnectWithEmptyPasswordOverInsecureConnection(TestContext ctx) {
    connect(options().setPassword("")).onComplete(ctx.asyncAssertSuccess(conn -> {
      ctx.assertEquals(1, authSwitchResponses.size());
      assertClearPassword(ctx, authSwitchResponses.get(0), "");
      conn.close().onComplete(ctx.asyncAssertSuccess());
    }));
  }

  @Test
  public void testConnectWithCleartextPasswordAllowed(TestContext ctx) {
    connect(cleartextPasswordAllowed()).onComplete(ctx.asyncAssertSuccess(conn -> {
      ctx.assertEquals(1, authSwitchResponses.size());
      assertClearPassword(ctx, authSwitchResponses.get(0), "secret");
      conn.close().onComplete(ctx.asyncAssertSuccess());
    }));
  }

  @Test
  public void testChangeUserWithCleartextPasswordAllowed(TestContext ctx) {
    switchPlugin = "mysql_native_password";
    switchPluginData = nonceData();
    connect(cleartextPasswordAllowed()).onComplete(ctx.asyncAssertSuccess(conn -> {
      switchPlugin = "mysql_clear_password";
      switchPluginData = new byte[0];
      conn.changeUser(otherUser()).onComplete(ctx.asyncAssertSuccess(v -> {
        ctx.assertEquals(2, authSwitchResponses.size());
        assertClearPassword(ctx, authSwitchResponses.get(1), "other-secret");
        conn.close().onComplete(ctx.asyncAssertSuccess());
      }));
    }));
  }

  @Test
  public void testServerDefaultPluginWithCleartextPasswordAllowed(TestContext ctx) {
    handshakePlugin = "mysql_clear_password";
    connect(cleartextPasswordAllowed()).onComplete(ctx.asyncAssertSuccess(conn -> {
      ctx.assertEquals(1, requests.size());
      ctx.assertEquals(1, authSwitchResponses.size());
      assertClearPassword(ctx, authSwitchResponses.get(0), "secret");
      conn.close().onComplete(ctx.asyncAssertSuccess());
    }));
  }

  @Test
  public void testConnectWithShortNonce(TestContext ctx) {
    switchPlugin = "mysql_native_password";
    switchPluginData = new byte[5];
    connect().onComplete(ctx.asyncAssertFailure(failure -> assertShortNonce(ctx, failure, 5)));
    clientDisconnected.future().onComplete(ctx.asyncAssertSuccess());
  }

  @Test
  public void testChangeUserWithShortNonce(TestContext ctx) {
    Async closed = ctx.async();
    connect(clearPasswordSelected()).onComplete(ctx.asyncAssertSuccess(conn -> {
      conn.closeHandler(v -> closed.complete());
      switchPlugin = "caching_sha2_password";
      switchPluginData = new byte[7];
      conn.changeUser(otherUser()).onComplete(ctx.asyncAssertFailure(failure -> assertShortNonce(ctx, failure, 7)));
    }));
  }

  @Test
  public void testConnectWithNativePassword(TestContext ctx) {
    switchPlugin = "mysql_native_password";
    switchPluginData = nonceData();
    connect().onComplete(ctx.asyncAssertSuccess(conn -> {
      ctx.assertEquals(1, authSwitchResponses.size());
      ctx.assertEquals(Buffer.buffer(Native41Authenticator.encode("secret".getBytes(StandardCharsets.UTF_8), NONCE)), authSwitchResponses.get(0));
      conn.close().onComplete(ctx.asyncAssertSuccess());
    }));
  }

  @Test
  public void testConnectWithFullAuthentication(TestContext ctx) throws Exception {
    switchPlugin = "caching_sha2_password";
    switchPluginData = nonceData();
    fullAuthenticationKeyPair = generateKeyPair();
    connect().onComplete(ctx.asyncAssertSuccess(conn -> {
      ctx.assertEquals(1, authSwitchResponses.size());
      ctx.assertEquals(Buffer.buffer(CachingSha2Authenticator.encode("secret".getBytes(StandardCharsets.UTF_8), NONCE)), authSwitchResponses.get(0));
      ctx.assertEquals(1, encryptedPasswords.size());
      assertEncryptedPassword(ctx, encryptedPasswords.get(0), "secret");
      conn.close().onComplete(ctx.asyncAssertSuccess());
    }));
  }

  @Test
  public void testChangeUserWithFullAuthentication(TestContext ctx) throws Exception {
    KeyPair keyPair = generateKeyPair();
    connect(clearPasswordSelected()).onComplete(ctx.asyncAssertSuccess(conn -> {
      switchPlugin = "caching_sha2_password";
      switchPluginData = nonceData();
      fullAuthenticationKeyPair = keyPair;
      conn.changeUser(otherUser()).onComplete(ctx.asyncAssertSuccess(v -> {
        ctx.assertEquals(2, authSwitchResponses.size());
        ctx.assertEquals(Buffer.buffer(CachingSha2Authenticator.encode("other-secret".getBytes(StandardCharsets.UTF_8), NONCE)), authSwitchResponses.get(1));
        ctx.assertEquals(1, encryptedPasswords.size());
        assertEncryptedPassword(ctx, encryptedPasswords.get(0), "other-secret");
        conn.close().onComplete(ctx.asyncAssertSuccess());
      }));
    }));
  }

  private static byte[] nonceData() {
    // the nonce followed by a 0x00 byte, as sent by the server
    return Arrays.copyOf(NONCE, NONCE.length + 1);
  }

  private static KeyPair generateKeyPair() throws Exception {
    KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    return generator.generateKeyPair();
  }

  private MySQLAuthOptions otherUser() {
    return new MySQLAuthOptions().setUser("other").setPassword("other-secret");
  }

  private MySQLConnectOptions options() {
    return new MySQLConnectOptions()
      .setHost("localhost")
      .setPort(server.actualPort())
      .setUser("user")
      .setPassword("secret")
      .setDatabase("db")
      .setSslMode(SslMode.DISABLED);
  }

  private MySQLConnectOptions clearPasswordSelected() {
    return options().setAuthenticationPlugin(MySQLAuthenticationPlugin.MYSQL_CLEAR_PASSWORD);
  }

  private MySQLConnectOptions cleartextPasswordAllowed() {
    return options().setAllowCleartextPassword(true);
  }

  private Future<MySQLConnection> connect() {
    return connect(options());
  }

  private Future<MySQLConnection> connect(MySQLConnectOptions options) {
    return MySQLConnection.connect(vertx, options);
  }

  private Future<MySQLConnection> connectOverDomainSocket() {
    String osName = System.getProperty("os.name");
    assumeTrue(osName != null && (osName.startsWith("Linux") || osName.startsWith("LINUX")));
    assumeTrue(Runtime.version().feature() >= 16);
    String path = new File(temporaryFolder.getRoot(), "mysql.sock").getAbsolutePath();
    return vertx.createNetServer().connectHandler(this::handleConnection)
      .listen(SocketAddress.domainSocketAddress(path))
      .compose(v -> connect(options().setHost(path)));
  }

  private void assertClearPassword(TestContext ctx, Buffer payload, String password) {
    // the clear password followed by a 0x00 byte
    ctx.assertEquals(Buffer.buffer(password.getBytes(StandardCharsets.UTF_8)).appendByte((byte) 0), payload);
  }

  private void assertEncryptedPassword(TestContext ctx, Buffer payload, String password) {
    byte[] scrambled;
    try {
      Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding");
      cipher.init(Cipher.DECRYPT_MODE, fullAuthenticationKeyPair.getPrivate());
      scrambled = cipher.doFinal(payload.getBytes());
    } catch (Exception e) {
      ctx.fail(e);
      return;
    }
    for (int i = 0; i < scrambled.length; i++) {
      scrambled[i] ^= NONCE[i % NONCE.length];
    }
    // the clear password followed by a 0x00 byte, scrambled with the nonce of the auth switch request
    ctx.assertEquals(Buffer.buffer(password.getBytes(StandardCharsets.UTF_8)).appendByte((byte) 0), Buffer.buffer(scrambled));
  }

  private void assertInsecureConnection(TestContext ctx, Throwable failure) {
    ctx.assertTrue(failure.getMessage().contains("the connection is not secure"), failure.getMessage());
  }

  private void assertShortNonce(TestContext ctx, Throwable failure, int received) {
    ctx.assertTrue(failure.getMessage().contains("expected 20 bytes of plugin data but received " + received), failure.getMessage());
  }

  private void handleConnection(NetSocket so) {
    so.write(handshake());
    so.closeHandler(v -> clientDisconnected.tryComplete());
    // the server first waits for a client request (the handshake response or COM_CHANGE_USER), answers it with an auth
    // switch request, then waits for the response to the auth switch request. When full authentication is enabled, it
    // then asks for the password, waits for the public key request, answers it with the public key, and waits for
    // the encrypted password
    int[] step = {0};
    Buffer[] pending = {Buffer.buffer()};
    so.handler(chunk -> {
      pending[0].appendBuffer(chunk);
      while (pending[0].length() >= 4) {
        int length = pending[0].getUnsignedMediumLE(0);
        if (pending[0].length() < 4 + length) {
          return;
        }
        int sequenceId = pending[0].getUnsignedByte(3);
        Buffer payload = pending[0].getBuffer(4, 4 + length);
        pending[0] = pending[0].getBuffer(4 + length, pending[0].length());
        switch (step[0]) {
          case 0:
            if (length == 1 && payload.getUnsignedByte(0) == COM_QUIT) {
              so.close();
              return;
            }
            requests.add(payload);
            step[0] = 1;
            so.write(authSwitchRequest(sequenceId + 1));
            break;
          case 1:
            authSwitchResponses.add(payload);
            if (fullAuthenticationKeyPair == null) {
              step[0] = 0;
              so.write(ok(sequenceId + 1));
            } else {
              step[0] = 2;
              so.write(packet(sequenceId + 1, Buffer.buffer().appendByte((byte) AUTH_MORE_DATA).appendByte((byte) FULL_AUTHENTICATION)));
            }
            break;
          case 2:
            if (length != 1 || payload.getUnsignedByte(0) != PUBLIC_KEY_REQUEST) {
              so.close();
              return;
            }
            step[0] = 3;
            so.write(packet(sequenceId + 1, Buffer.buffer().appendByte((byte) AUTH_MORE_DATA).appendString(publicKey())));
            break;
          default:
            encryptedPasswords.add(payload);
            step[0] = 0;
            so.write(ok(sequenceId + 1));
            break;
        }
      }
    });
  }

  private static Buffer ok(int sequenceId) {
    return packet(sequenceId, Buffer.buffer().appendByte((byte) 0).appendBytes(new byte[]{0, 0, 2, 0, 0, 0}));
  }

  private String publicKey() {
    String encoded = Base64.getMimeEncoder().encodeToString(fullAuthenticationKeyPair.getPublic().getEncoded());
    return "-----BEGIN PUBLIC KEY-----\n" + encoded + "\n-----END PUBLIC KEY-----\n";
  }

  private Buffer handshake() {
    Buffer payload = Buffer.buffer();
    payload.appendByte((byte) 10); // protocol version
    payload.appendString("8.0.30").appendByte((byte) 0); // server version
    payload.appendIntLE(1); // connection id
    payload.appendBytes(new byte[8]); // auth plugin data, part 1
    payload.appendByte((byte) 0); // filler
    int capabilities = CLIENT_PROTOCOL_41 | CLIENT_SECURE_CONNECTION | CLIENT_PLUGIN_AUTH;
    payload.appendUnsignedShortLE(capabilities & 0xFFFF);
    payload.appendByte((byte) 45); // character set
    payload.appendUnsignedShortLE(2); // status flags
    payload.appendUnsignedShortLE(capabilities >>> 16);
    payload.appendByte((byte) 21); // length of the auth plugin data
    payload.appendBytes(new byte[10]); // reserved
    payload.appendBytes(new byte[12]); // auth plugin data, part 2
    payload.appendByte((byte) 0); // reserved
    payload.appendString(handshakePlugin).appendByte((byte) 0);
    return packet(0, payload);
  }

  private Buffer authSwitchRequest(int sequenceId) {
    Buffer payload = Buffer.buffer();
    payload.appendByte((byte) 0xFE);
    payload.appendString(switchPlugin).appendByte((byte) 0);
    payload.appendBytes(switchPluginData);
    return packet(sequenceId, payload);
  }

  private static Buffer packet(int sequenceId, Buffer payload) {
    return Buffer.buffer().appendMediumLE(payload.length()).appendByte((byte) sequenceId).appendBuffer(payload);
  }
}
