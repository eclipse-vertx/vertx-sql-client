/*
 * Copyright (C) 2017 Julien Viet
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */
package io.vertx.mysqlclient.impl.codec;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.CombinedChannelDuplexHandler;
import io.vertx.mysqlclient.impl.MySQLSocketConnection;
import io.vertx.sqlclient.ClosedConnectionException;
import io.vertx.sqlclient.impl.command.CommandBase;
import io.vertx.sqlclient.impl.command.CommandResponse;

import java.util.ArrayDeque;

public class MySQLCodec extends CombinedChannelDuplexHandler<MySQLDecoder, MySQLEncoder> {

  private final ArrayDeque<CommandCodec<?, ?>> inflight;
  private final MySQLEncoder encoder;
  private ChannelHandlerContext chctx;
  private Throwable failure;

  public MySQLCodec(MySQLSocketConnection mySQLSocketConnection, int maxAllowedPacket) {
    inflight = new ArrayDeque<>();
    encoder = new MySQLEncoder(this, mySQLSocketConnection);
    MySQLDecoder decoder = new MySQLDecoder(this, maxAllowedPacket);
    init(decoder, encoder);
  }

  @Override
  public void handlerAdded(ChannelHandlerContext ctx) throws Exception {
    chctx = ctx;
    super.handlerAdded(ctx);
  }

  @Override
  public void channelInactive(ChannelHandlerContext ctx) throws Exception {
    if (failure == null) {
      failure = ClosedConnectionException.INSTANCE;
    }
    try {
      // Let the connection handle the close before the commands fail.
      // A failure handler then cannot give the closed connection to a pool waiter.
      super.channelInactive(ctx);
    } finally {
      clearInflightCommands(ClosedConnectionException.INSTANCE);
    }
  }

  public boolean add(CommandCodec<?, ?> codec) {
    if (failure == null) {
      inflight.add(codec);
      return true;
    } else {
      fail(codec, failure);
      return false;
    }
  }

  public CommandCodec<?, ?> poll() {
    return inflight.poll();
  }

  public CommandCodec<?, ?> peek() {
    return inflight.peek();
  }

  void failAndClose(Throwable cause) {
    failure = cause;
    encoder.fireCommandResponse(CommandResponse.failure(cause));
    chctx.close();
  }

  private void clearInflightCommands(Throwable cause) {
    CommandCodec<?, ?> codec;
    while ((codec = inflight.poll()) != null) {
      fail(codec, cause);
    }
  }

  private void fail(CommandCodec<?, ?> codec, Throwable cause) {
    CommandResponse<Object> response = CommandResponse.failure(cause);
    response.cmd = (CommandBase) codec.cmd;
    chctx.fireChannelRead(response);
  }

  /**
   * check the pending command queue and complete handling the command directly if the command request will not receive a server response
   */
  void checkFireAndForgetCommands() {
    if (failure != null) {
      // The pending commands fail when the channel becomes inactive
      return;
    }
    // check if there is any completed command
    CommandCodec<?, ?> commandCodec;
    while ((commandCodec = inflight.peek()) != null && commandCodec.expectNoResponsePacket()) {
      commandCodec.decodePayload(null, 0);
    }
  }
}
