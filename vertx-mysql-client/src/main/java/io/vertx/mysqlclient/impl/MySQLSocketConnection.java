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

package io.vertx.mysqlclient.impl;

import io.netty.channel.ChannelPipeline;
import io.vertx.core.Completable;
import io.vertx.core.Future;
import io.vertx.core.Promise;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.internal.ContextInternal;
import io.vertx.core.internal.net.NetSocketInternal;
import io.vertx.core.net.ClientSSLOptions;
import io.vertx.core.spi.metrics.ClientMetrics;
import io.vertx.mysqlclient.MySQLAuthenticationPlugin;
import io.vertx.mysqlclient.MySQLConnectOptions;
import io.vertx.mysqlclient.SslMode;
import io.vertx.mysqlclient.impl.codec.*;
import io.vertx.mysqlclient.impl.command.InitialHandshakeCommand;
import io.vertx.sqlclient.SqlConnectOptions;
import io.vertx.sqlclient.codec.CommandMessage;
import io.vertx.sqlclient.codec.SocketConnectionBase;
import io.vertx.sqlclient.internal.PreparedStatement;
import io.vertx.sqlclient.internal.QueryResultHandler;
import io.vertx.sqlclient.spi.DatabaseMetadata;
import io.vertx.sqlclient.spi.connection.Connection;
import io.vertx.sqlclient.spi.protocol.*;

import java.nio.charset.Charset;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

/**
 * @author <a href="mailto:julien@julienviet.com">Julien Viet</a>
 */
public class MySQLSocketConnection extends SocketConnectionBase {

  private final MySQLConnectOptions connectOptions;
  private final AtomicBoolean clearPasswordWarned;
  public MySQLDatabaseMetadata metaData;
  private MySQLCodec codec;

  public MySQLSocketConnection(NetSocketInternal socket,
                               ClientMetrics clientMetrics,
                               MySQLConnectOptions connectOptions,
                               boolean cachePreparedStatements,
                               int preparedStatementCacheSize,
                               Predicate<String> preparedStatementCacheSqlFilter,
                               int pipeliningLimit,
                               ContextInternal context,
                               AtomicBoolean clearPasswordWarned) {
    super(socket, clientMetrics, cachePreparedStatements, preparedStatementCacheSize, preparedStatementCacheSqlFilter, pipeliningLimit, context);
    this.connectOptions = connectOptions;
    this.clearPasswordWarned = clearPasswordWarned;
  }

  void sendStartupMessage(String username,
                          String password,
                          String database,
                          MySQLCollation collation,
                          Buffer serverRsaPublicKey,
                          Map<String, String> properties,
                          SslMode sslMode,
                          ClientSSLOptions sslOptions,
                          int initialCapabilitiesFlags,
                          Charset charsetEncoding,
                          MySQLAuthenticationPlugin authenticationPlugin,
                          Promise<Connection> completionHandler) {
    InitialHandshakeCommand cmd = new InitialHandshakeCommand(this, username, password, database, collation, serverRsaPublicKey, properties, sslMode, sslOptions, initialCapabilitiesFlags, charsetEncoding, authenticationPlugin);
    schedule(context, cmd).onComplete(completionHandler);
  }

  @Override
  protected SqlConnectOptions connectOptions() {
    return connectOptions;
  }

  /**
   * @return the directory local files may be read from when the server issues a {@code LOCAL INFILE}
   * request, or {@code null} when the feature is disabled
   */
  public String localInfileDirectory() {
    return connectOptions.getLocalInfileDirectory();
  }

  /**
   * @return whether the password can be sent in clear text over a connection that uses neither TLS nor a Unix
   * domain socket
   */
  public boolean allowCleartextPassword() {
    return connectOptions.isAllowCleartextPassword();
  }

  /**
   * @return a flag shared by the connections of a connection factory, set once the warning about the password sent
   * in clear text over an insecure connection has been logged
   */
  public AtomicBoolean clearPasswordWarned() {
    return clearPasswordWarned;
  }

  @Override
  public void init() {
    codec = new MySQLCodec(this, connectOptions.getMaxAllowedPacket());
    ChannelPipeline pipeline = socket.channelHandlerContext().pipeline();
    pipeline.addBefore("handler", "codec", codec);
    pipeline.addBefore("codec", "packetDecoder", new MySQLPacketDecoder());
    super.init();
  }

  @Override
  protected CommandMessage<?, ?> toMessage(ExtendedQueryCommand<?> command, PreparedStatement preparedStatement) {
    if (command.isBatch()) {
      return new ExtendedBatchQueryMySQLCommand<>(command, (MySQLPreparedStatement) preparedStatement);
    } else {
      return new ExtendedQueryMySQLCommand<>(command, (MySQLPreparedStatement) preparedStatement);
    }
  }

  @Override
  protected CommandMessage<?, ?> toMessage(CommandBase<?> command) {
    return MySQLCommand.wrap(command);
  }

  @Override
  protected <R> void doSchedule(CommandBase<R> cmd, Completable<R> handler) {
    if (cmd instanceof TxCommand) {
      TxCommand<R> tx = (TxCommand<R>) cmd;
      SimpleQueryCommand<Void> cmd2 = new SimpleQueryCommand<>(
        tx.kind().sql(),
        false,
        false,
        SocketConnectionBase.NULL_COLLECTOR,
        QueryResultHandler.NOOP_HANDLER);
      super.doSchedule(cmd2, (res, err) -> handler.complete(tx.result(), err));
    } else if (cmd instanceof SavepointCommand) {
      SavepointCommand<R> savepoint = (SavepointCommand<R>) cmd;
      SimpleQueryCommand<Void> cmd2 = new SimpleQueryCommand<>(
        savepoint.sql(),
        false,
        false,
        SocketConnectionBase.NULL_COLLECTOR,
        QueryResultHandler.NOOP_HANDLER);
      super.doSchedule(cmd2, (res, err) -> handler.complete(savepoint.result(), err));
    } else {
      super.doSchedule(cmd, handler);
    }
  }

  @Override
  protected void handleMessage(Object msg) {
    if (msg == ClearCachedStatementsEvent.INSTANCE) {
      clearCachedStatements();
    } else {
      super.handleMessage(msg);
    }
  }

  public boolean isUsingDomainSocket() {
    return socket.remoteAddress().isDomainSocket();
  }

  public Future<Void> upgradeToSsl(ClientSSLOptions sslOptions) {
    return socket.upgradeToSsl(sslOptions);
  }

  @Override
  public String system() {
    return metaData.system();
  }

  @Override
  public DatabaseMetadata databaseMetadata() {
    return metaData;
  }
}
