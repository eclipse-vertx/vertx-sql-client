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

package io.vertx.tests.pgclient;

import io.vertx.core.Vertx;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.net.ClientSSLOptions;
import io.vertx.core.net.NetServer;
import io.vertx.core.net.NetServerOptions;
import io.vertx.core.net.PemKeyCertOptions;
import io.vertx.ext.unit.Async;
import io.vertx.ext.unit.TestContext;
import io.vertx.ext.unit.junit.VertxUnitRunner;
import io.vertx.pgclient.ChannelBinding;
import io.vertx.pgclient.PgConnectOptions;
import io.vertx.pgclient.PgConnection;
import io.vertx.pgclient.SslMode;
import io.vertx.tests.pgclient.junit.ContainerPgRule;
import org.junit.After;
import org.junit.Before;
import org.junit.ClassRule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(VertxUnitRunner.class)
public class PgChannelBindingRequireTest {

  @ClassRule
  public static final ContainerPgRule rule = new ContainerPgRule().ssl(true);

  private Vertx vertx;

  @Before
  public void setup() {
    vertx = Vertx.vertx();
  }

  @After
  public void teardown(TestContext ctx) {
    vertx.close().onComplete(ctx.asyncAssertSuccess());
  }

  @Test(timeout = 10000)
  public void testRejectMd5(TestContext ctx) {
    assertRejected(ctx, authentication(5, Buffer.buffer().appendInt(1234)), "authentication type 5");
  }

  @Test(timeout = 10000)
  public void testRejectCleartext(TestContext ctx) {
    assertRejected(ctx, authentication(3, Buffer.buffer()), "authentication type 3");
  }

  @Test(timeout = 10000)
  public void testRejectMissingScramSha256Plus(TestContext ctx) {
    Buffer mechanisms = Buffer.buffer("SCRAM-SHA-256\u0000\u0000");
    Buffer response = authentication(10, mechanisms).appendBuffer(authentication(11, Buffer.buffer("r=invalid")));
    assertRejected(ctx, response, "does not offer SCRAM-SHA-256-PLUS");
  }

  @Test(timeout = 10000)
  public void testRejectTrust(TestContext ctx) {
    assertRejected(ctx, authentication(0, Buffer.buffer()), "not verified");
  }

  @Test(timeout = 10000)
  public void testScramSha256PlusConnection(TestContext ctx) {
    PgConnectOptions options = rule.options()
      .setUser("saslscram")
      .setPassword("saslscrampwd")
      .setSslMode(SslMode.REQUIRE)
      .setChannelBinding(ChannelBinding.REQUIRE)
      .setSslOptions(new ClientSSLOptions().setTrustAll(true));

    PgConnection.connect(vertx, options).onComplete(ctx.asyncAssertSuccess(conn -> {
      ctx.assertTrue(conn.isSSL());
      conn.close();
    }));
  }

  @Test(timeout = 10000)
  public void testRejectMissingSaslFinal(TestContext ctx) {
    // A malicious server selects SCRAM-SHA-256-PLUS but skips the AuthenticationSASLFinal message,
    // so the client never verifies the server signature
    NetServerOptions serverOptions = new NetServerOptions()
      .setSsl(false)
      .setKeyCertOptions(new PemKeyCertOptions().setCertPath("tls/server.crt").setKeyPath("tls/server.key"));
    NetServer server = vertx.createNetServer(serverOptions).connectHandler(socket -> {
      AtomicInteger state = new AtomicInteger();
      socket.handler(data -> {
        switch (state.getAndIncrement()) {
          case 0:
            // SSLRequest: accept and upgrade the connection so that channel binding data is available
            socket.write(Buffer.buffer().appendByte((byte) 'S'));
            socket.upgradeToSsl().onComplete(ctx.asyncAssertSuccess());
            break;
          case 1:
            // StartupMessage: offer SCRAM-SHA-256-PLUS only
            socket.write(authentication(10, Buffer.buffer("SCRAM-SHA-256-PLUS\u0000\u0000")));
            break;
          case 2:
            // SASLInitialResponse: reply with a server first message reusing the client nonce
            socket.write(authentication(11, Buffer.buffer("r=" + clientNonce(data) + "serverNonce,s=c2FsdA==,i=4096")));
            break;
          default:
            // SASLResponse: skip AuthenticationSASLFinal and pretend the authentication succeeded
            socket.write(authentication(0, Buffer.buffer()));
            break;
        }
      });
    });

    PgConnectOptions options = new PgConnectOptions()
      .setSslMode(SslMode.REQUIRE)
      .setSslOptions(new ClientSSLOptions().setTrustAll(true));
    assertRejected(ctx, server, options, "not verified");
  }

  private void assertRejected(TestContext ctx, Buffer response, String reason) {
    NetServer server = vertx.createNetServer().connectHandler(socket ->
      socket.handler(data -> {
        socket.handler(null);
        socket.write(response);
      }));

    assertRejected(ctx, server, new PgConnectOptions(), reason);
  }

  private void assertRejected(TestContext ctx, NetServer server, PgConnectOptions options, String reason) {
    Async async = ctx.async();

    server.listen(0, "localhost").onComplete(ctx.asyncAssertSuccess(v -> {
      options
        .setHost("localhost")
        .setPort(server.actualPort())
        .setUser("postgres")
        .setPassword("postgres")
        .setChannelBinding(ChannelBinding.REQUIRE);
      long timer = vertx.setTimer(5000, id -> {
        ctx.fail("connect future did not complete within five seconds");
        async.complete();
      });
      PgConnection.connect(vertx, options).onComplete(ar -> {
        vertx.cancelTimer(timer);
        ctx.assertTrue(ar.failed());
        ctx.assertTrue(ar.cause().getMessage().contains("Channel binding is required"), ar.cause().toString());
        ctx.assertTrue(ar.cause().getMessage().contains(reason), ar.cause().toString());
        server.close();
        async.complete();
      });
    }));
  }

  /**
   * Extracts the client nonce of a SASLInitialResponse message.
   * The nonce is the value of the "r" attribute, the last attribute of the client first message.
   */
  private static String clientNonce(Buffer saslInitialResponse) {
    String message = saslInitialResponse.toString(StandardCharsets.UTF_8);
    // A SCRAM nonce never contains a comma, so the last ",r=" starts the nonce attribute
    return message.substring(message.lastIndexOf(",r=") + 3);
  }

  private static Buffer authentication(int type, Buffer payload) {
    return Buffer.buffer()
      .appendByte((byte) 'R')
      .appendInt(8 + payload.length())
      .appendInt(type)
      .appendBuffer(payload);
  }
}
