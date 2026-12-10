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
import io.netty.buffer.CompositeByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.vertx.core.internal.logging.Logger;
import io.vertx.core.internal.logging.LoggerFactory;
import io.vertx.sqlclient.codec.CommandResponse;

import static io.vertx.mysqlclient.impl.protocol.Packets.ERROR_PACKET_HEADER;
import static io.vertx.mysqlclient.impl.protocol.Packets.PACKET_PAYLOAD_LENGTH_LIMIT;

class MySQLDecoder extends ChannelInboundHandlerAdapter {

  private static final Logger logger = LoggerFactory.getLogger(MySQLDecoder.class);

  private final MySQLCodec codec;
  private final int maxAllowedPacket;
  private ByteBuf payload;
  private short sequenceId;

  MySQLDecoder(MySQLCodec codec, int maxAllowedPacket) {
    this.codec = codec;
    this.maxAllowedPacket = maxAllowedPacket;
  }

  @Override
  public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
    ByteBuf packet = (ByteBuf) msg;
    int payloadLength = packet.readUnsignedMediumLE();
    sequenceId = packet.readUnsignedByte();
    if (payload != null) {
      CompositeByteBuf compositeByteBuf = (CompositeByteBuf) payload;
      compositeByteBuf.addComponent(true, packet);
      if (compositeByteBuf.readableBytes() > maxAllowedPacket) {
        releaseMessage();
        if (codec.poll() != null) {
          ctx.fireChannelRead(CommandResponse.failure("MySQL reassembled message size exceeds limit of " + maxAllowedPacket + " bytes"));
        } else {
          logger.warn("MySQL reassembled message size exceeds limit of " + maxAllowedPacket + " bytes, no command in flight");
        }
        ctx.close();
        return;
      }
    } else if (payloadLength >= PACKET_PAYLOAD_LENGTH_LIMIT) {
      payload = ctx.alloc().compositeDirectBuffer().addComponent(true, packet);
    } else {
      payload = packet;
    }
    if (payloadLength < PACKET_PAYLOAD_LENGTH_LIMIT) {
      decodePackets();
    }
  }

  @Override
  public void handlerRemoved(ChannelHandlerContext ctx) throws Exception {
    releaseMessage();
  }

  private void releaseMessage() {
    if (payload != null) {
      payload.release();
      payload = null;
    }
  }

  private void decodePackets() {
    try {
      codec.checkFireAndForgetCommands();
      MySQLCommand<?, ?> ctx = codec.peek();
      if (ctx == null) {
        // The server can send an unsolicited ERR packet before closing the connection,
        // e.g. ER_CLIENT_INTERACTION_TIMEOUT (4031) when wait_timeout expires
        if (payload.isReadable() && payload.getUnsignedByte(payload.readerIndex()) == ERROR_PACKET_HEADER) {
          throw MySQLCommand.decodeErrorPacketPayload(payload);
        }
        throw new IllegalStateException("No command codec for packet");
      }
      ctx.sequenceId = sequenceId + 1;
      ctx.decodePayload(payload, payload.readableBytes());
      codec.checkFireAndForgetCommands();
    } finally {
      releaseMessage();
    }
  }
}
