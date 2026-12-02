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
package io.vertx.mysqlclient.impl.codec;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import io.vertx.mysqlclient.MySQLConnectOptions;
import io.vertx.mysqlclient.impl.MySQLParamDesc;
import io.vertx.mysqlclient.impl.protocol.ColumnDefinition;
import io.vertx.sqlclient.ClosedConnectionException;
import io.vertx.sqlclient.impl.QueryResultHandler;
import io.vertx.sqlclient.impl.command.CloseStatementCommand;
import io.vertx.sqlclient.impl.command.CommandBase;
import io.vertx.sqlclient.impl.command.CommandResponse;
import io.vertx.sqlclient.impl.command.QueryCommandBase;
import io.vertx.sqlclient.impl.command.SimpleQueryCommand;
import org.junit.After;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Checks that every command written to the codec receives exactly one response when the connection fails.
 */
public class MySQLCodecTest {

  private final List<CommandResponse<?>> responses = new ArrayList<>();
  private final List<String> events = new ArrayList<>();
  private final List<Throwable> exceptions = new ArrayList<>();
  private CommandBase<?> failingCommand;
  private CommandBase<?> commandWrittenOnFailure;
  private EmbeddedChannel channel;

  @After
  public void tearDown() {
    if (channel != null) {
      channel.finishAndReleaseAll();
    }
  }

  @Test
  public void testEveryInflightCommandFailsWhenTheConnectionCloses() {
    SimpleQueryCommand<Void> first = query("SELECT 1");
    SimpleQueryCommand<Void> second = query("SELECT 2");
    connect(MySQLConnectOptions.DEFAULT_MAX_ALLOWED_PACKET);

    channel.writeOutbound(first, second);
    assertTrue(responses.isEmpty());
    channel.close();

    assertResponses(first, second);
    assertFailures(ClosedConnectionException.INSTANCE);
  }

  @Test
  public void testCommandWrittenByAFailureHandlerFails() {
    SimpleQueryCommand<Void> query = query("SELECT 1");
    SimpleQueryCommand<Void> rollback = query("ROLLBACK");
    connect(MySQLConnectOptions.DEFAULT_MAX_ALLOWED_PACKET);
    // For example, a transaction rolls back when one of its queries fails
    writeOnFailure(query, rollback);

    channel.writeOutbound(query);
    channel.close();

    assertResponses(query, rollback);
    assertFailures(ClosedConnectionException.INSTANCE);
  }

  @Test
  public void testConnectionHandlesTheCloseBeforeInflightCommandsFail() {
    connect(MySQLConnectOptions.DEFAULT_MAX_ALLOWED_PACKET);

    channel.writeOutbound(query("SELECT 1"));
    channel.close();

    // Otherwise a failure handler can return the closed connection to a pool waiter
    assertEquals(Arrays.asList("inactive", "response"), events);
  }

  @Test
  public void testCommandWrittenByAFailureHandlerDoesNotCompleteAStatementClose() {
    SimpleQueryCommand<Void> first = query("SELECT 1");
    CloseStatementCommand close = closeStatement();
    SimpleQueryCommand<Void> last = query("SELECT 2");
    SimpleQueryCommand<Void> rollback = query("ROLLBACK");
    connect(MySQLConnectOptions.DEFAULT_MAX_ALLOWED_PACKET);
    writeOnFailure(first, rollback);

    // The statement close expects no server response, but it waits behind the first query
    channel.writeOutbound(first, close, last);
    channel.close();

    assertResponses(first, rollback, close, last);
    assertFailures(ClosedConnectionException.INSTANCE);
    assertTrue("Unexpected exceptions: " + exceptions, exceptions.isEmpty());
  }

  @Test
  public void testOversizedMessageFailsEveryCommand() {
    int maxAllowedPacket = 64;
    SimpleQueryCommand<Void> first = query("SELECT 1");
    CloseStatementCommand close = closeStatement();
    SimpleQueryCommand<Void> last = query("SELECT 2");
    SimpleQueryCommand<Void> rollback = query("ROLLBACK");
    connect(maxAllowedPacket);
    writeOnFailure(first, rollback);
    channel.writeOutbound(first, close, last);

    // The second packet of the response makes the reassembled message exceed the limit
    channel.writeInbound(packet(0xFFFFFF, 0, maxAllowedPacket), packet(0xFFFFFF, 1, maxAllowedPacket));
    channel.runPendingTasks();

    assertResponses(first, rollback, close, last);
    Throwable oversized = responses.get(0).toAsyncResult().cause();
    assertTrue(String.valueOf(oversized), oversized.getMessage().contains("exceeds limit"));
    assertSame(oversized, responses.get(1).toAsyncResult().cause());
    assertSame(ClosedConnectionException.INSTANCE, responses.get(2).toAsyncResult().cause());
    assertSame(ClosedConnectionException.INSTANCE, responses.get(3).toAsyncResult().cause());
  }

  private void connect(int maxAllowedPacket) {
    channel = new EmbeddedChannel(new TestCodec(maxAllowedPacket), new ConnectionHandler());
  }

  private void writeOnFailure(CommandBase<?> failing, CommandBase<?> written) {
    failingCommand = failing;
    commandWrittenOnFailure = written;
  }

  private void assertResponses(CommandBase<?>... expected) {
    List<String> actual = new ArrayList<>();
    for (CommandResponse<?> response : responses) {
      actual.add(describe(response.cmd));
    }
    List<String> commands = new ArrayList<>();
    for (CommandBase<?> command : expected) {
      commands.add(describe(command));
    }
    assertEquals(commands, actual);
  }

  private static String describe(CommandBase<?> command) {
    return command instanceof SimpleQueryCommand ? ((SimpleQueryCommand<?>) command).sql() : command.getClass().getSimpleName();
  }

  private void assertFailures(Throwable cause) {
    for (CommandResponse<?> response : responses) {
      assertTrue(describe(response.cmd) + " did not fail", response.toAsyncResult().failed());
      assertSame(cause, response.toAsyncResult().cause());
    }
  }

  private static SimpleQueryCommand<Void> query(String sql) {
    return new SimpleQueryCommand<>(sql, false, false, QueryCommandBase.NULL_COLLECTOR, QueryResultHandler.NOOP_HANDLER);
  }

  private static CloseStatementCommand closeStatement() {
    return new CloseStatementCommand(new MySQLPreparedStatement("SELECT ?", 1, new MySQLParamDesc(new ColumnDefinition[0]), false));
  }

  private static ByteBuf packet(int payloadLength, int sequenceId, int bodyLength) {
    return Unpooled.buffer()
      .writeMediumLE(payloadLength)
      .writeByte(sequenceId)
      .writeZero(bodyLength);
  }

  /**
   * Sets the character set that the handshake normally sets.
   */
  private static class TestCodec extends MySQLCodec {
    TestCodec(int maxAllowedPacket) {
      super(null, maxAllowedPacket);
      outboundHandler().encodingCharset = StandardCharsets.UTF_8;
    }
  }

  /**
   * Records what reaches the connection handler that follows the codec in the pipeline.
   */
  private class ConnectionHandler extends ChannelInboundHandlerAdapter {
    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) {
      CommandResponse<?> response = (CommandResponse<?>) msg;
      events.add("response");
      responses.add(response);
      if (response.cmd == failingCommand) {
        ctx.write(commandWrittenOnFailure);
      }
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) {
      events.add("inactive");
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
      exceptions.add(cause);
    }
  }
}
