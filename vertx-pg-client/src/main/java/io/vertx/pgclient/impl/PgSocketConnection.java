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

package io.vertx.pgclient.impl;

import io.netty.channel.ChannelPipeline;
import io.netty.handler.codec.DecoderException;
import io.vertx.core.*;
import io.vertx.core.buffer.Buffer;
import io.vertx.core.internal.ContextInternal;
import io.vertx.core.internal.logging.Logger;
import io.vertx.core.internal.logging.LoggerFactory;
import io.vertx.core.internal.net.NetSocketInternal;
import io.vertx.core.net.ClientSSLOptions;
import io.vertx.core.spi.metrics.ClientMetrics;
import io.vertx.pgclient.ChannelBinding;
import io.vertx.pgclient.PgConnectOptions;
import io.vertx.pgclient.PgException;
import io.vertx.pgclient.impl.codec.*;
import io.vertx.sqlclient.PropertyKind;
import io.vertx.sqlclient.Row;
import io.vertx.sqlclient.codec.CommandMessage;
import io.vertx.sqlclient.codec.SocketConnectionBase;
import io.vertx.sqlclient.internal.PreparedStatement;
import io.vertx.sqlclient.internal.QueryResultHandler;
import io.vertx.sqlclient.internal.RowDescriptorBase;
import io.vertx.sqlclient.spi.DatabaseMetadata;
import io.vertx.sqlclient.spi.connection.Connection;
import io.vertx.sqlclient.spi.protocol.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import java.util.stream.Collector;
import java.util.stream.Collectors;

/**
 * @author <a href="mailto:julien@julienviet.com">Julien Viet</a>
 */
public class PgSocketConnection extends SocketConnectionBase {

  private static final Logger logger = LoggerFactory.getLogger(PgSocketConnection.class);

  private PgCodec codec;
  private final boolean useLayer7Proxy;
  public int processId;
  public int secretKey;
  public PgDatabaseMetadata dbMetaData;
  private PgConnectOptions connectOptions;

  public PgSocketConnection(NetSocketInternal socket,
                            ClientMetrics metrics,
                            PgConnectOptions connectOptions,
                            boolean cachePreparedStatements,
                            int preparedStatementCacheSize,
                            Predicate<String> preparedStatementCacheSqlFilter,
                            int pipeliningLimit,
                            boolean useLayer7Proxy,
                            ContextInternal context) {
    super(socket, metrics, cachePreparedStatements, preparedStatementCacheSize, preparedStatementCacheSqlFilter, pipeliningLimit, context);
    this.connectOptions = connectOptions;
    this.useLayer7Proxy = useLayer7Proxy;
  }

  @Override
  protected PgConnectOptions connectOptions() {
    return connectOptions;
  }

  @Override
  public void init() {
    codec = new PgCodec(useLayer7Proxy);
    ChannelPipeline pipeline = socket.channelHandlerContext().pipeline();
    pipeline.addBefore("handler", "codec", codec);
    super.init();
  }

  Future<Connection> sendStartupMessage(String username, String password, String database, Map<String, String> properties, AtomicBoolean extensionTypesWarned) {
    InitCommand cmd = new InitCommand(this, username, password, database, properties);
    Promise<Connection> promise = context.promise();
    schedule(cmd, promise);
    List<String> extensions = enabledExtensions();
    if (extensions.isEmpty()) {
      return promise.future();
    }
    return promise.future().compose(conn -> discoverExtensionTypes(extensions, extensionTypesWarned).map(conn));
  }

  private List<String> enabledExtensions() {
    List<String> extensions = new ArrayList<>();
    if (connectOptions.isHstoreTypeEnabled()) {
      extensions.add(PgCodec.HSTORE_EXTENSION);
    }
    return extensions;
  }

  private Future<Void> discoverExtensionTypes(List<String> extensions, AtomicBoolean warned) {
    String sql = "SELECT e.extname, t.typname, t.oid FROM pg_catalog.pg_type t " +
      "JOIN pg_catalog.pg_depend d ON d.classid OPERATOR(pg_catalog.=) 'pg_catalog.pg_type'::pg_catalog.regclass " +
      "AND d.objid OPERATOR(pg_catalog.=) t.oid AND d.deptype OPERATOR(pg_catalog.=) 'e' " +
      "JOIN pg_catalog.pg_extension e ON d.refclassid OPERATOR(pg_catalog.=) 'pg_catalog.pg_extension'::pg_catalog.regclass " +
      "AND e.oid OPERATOR(pg_catalog.=) d.refobjid " +
      "WHERE e.extname OPERATOR(pg_catalog.=) ANY (ARRAY" + extensions.stream().collect(Collectors.joining("', '", "['", "']")) + "::pg_catalog.name[])";
    Collector<Row, ?, Map<String, Integer>> collector = Collectors.toMap(
      row -> row.getString(0) + "." + row.getString(1),
      row -> (int) Long.parseLong(row.getString(2)));
    ExtensionTypesHandler handler = new ExtensionTypesHandler();
    SimpleQueryCommand<Map<String, Integer>> cmd = new SimpleQueryCommand<>(sql, false, false, collector, handler);
    Promise<Boolean> promise = context.promise();
    schedule(cmd, promise);
    return promise.future().transform(ar -> {
      if (ar.succeeded()) {
        List<String> missing = codec.registerExtensionTypes(extensions, handler.oids);
        if (!missing.isEmpty()) {
          warn(warned, "The extension types " + String.join(", ", missing) + " were not found in the database");
        }
      } else if (ar.cause() instanceof PgException) {
        warn(warned, "The lookup of the extension types failed, they are not available: " + ar.cause().getMessage());
      } else {
        return context.failedFuture(ar.cause());
      }
      return context.succeededFuture();
    });
  }

  private static void warn(AtomicBoolean warned, String message) {
    if (warned.compareAndSet(false, true)) {
      logger.warn(message);
    } else if (logger.isDebugEnabled()) {
      logger.debug(message);
    }
  }

  private static class ExtensionTypesHandler implements QueryResultHandler<Map<String, Integer>> {

    Map<String, Integer> oids = Map.of();

    @Override
    public <V> void addProperty(PropertyKind<V> property, V value) {
    }

    @Override
    public void handleResult(int updatedCount, int size, RowDescriptorBase desc, Map<String, Integer> result, Throwable failure) {
      if (failure == null && result != null) {
        oids = result;
      }
    }
  }

  Future<Void> sendCancelRequestMessage(int processId, int secretKey) {
    Buffer buffer = Buffer.buffer(16);
    buffer.appendInt(16);
    // cancel request code
    buffer.appendInt(80877102);
    buffer.appendInt(processId);
    buffer.appendInt(secretKey);

    return socket.write(buffer).andThen(ar -> {
      if (ar.succeeded()) {
        // directly close this connection
        if (status == Status.CONNECTED) {
          status = Status.CLOSING;
          socket.close();
        }
      }
    });
  }

  @Override
  protected void handleMessage(Object msg) {
    super.handleMessage(msg);
    if (msg instanceof Notification || msg instanceof TxStatusEvent || msg instanceof NoticeResponse) {
      handleEvent(msg);
    }
  }

  public int getProcessId() {
    return processId;
  }

  public int getSecretKey() {
    return secretKey;
  }

  public ChannelBinding channelBinding() {
    return connectOptions.getChannelBinding();
  }

  @Override
  public DatabaseMetadata databaseMetadata() {
    return dbMetaData;
  }

  void upgradeToSSLConnection(ClientSSLOptions sslOptions, Handler<AsyncResult<Void>> completionHandler) {
    ChannelPipeline pipeline = socket.channelHandlerContext().pipeline();
    Promise<Void> upgradePromise = Promise.promise();
    upgradePromise.future().onComplete(ar->{
      if (ar.succeeded()) {
        completionHandler.handle(Future.succeededFuture());
      } else {
        Throwable cause = ar.cause();
        if (cause instanceof DecoderException) {
          DecoderException err = (DecoderException) cause;
          cause = err.getCause();
        }
        completionHandler.handle(Future.failedFuture(cause));
      }
    });
    pipeline.addBefore("handler", "initiate-ssl-handler", new InitiateSslHandler(this, sslOptions, upgradePromise));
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
  protected CommandMessage<?, ?> toMessage(ExtendedQueryCommand<?> command, PreparedStatement preparedStatement) {
    return new ExtendedQueryPgCommandMessage<>((ExtendedQueryCommand<?>) command, preparedStatement);
  }

  @Override
  protected CommandMessage<?, ?> toMessage(CommandBase<?> command) {
    return PgCommandMessage.wrap(command);
  }

  @Override
  public boolean isIndeterminatePreparedStatementError(Throwable error) {
    if (error instanceof PgException) {
      String sqlState = ((PgException) error).getSqlState();
      return "42P18".equals(sqlState) || "42804".equals(sqlState) || "42P08".equals(sqlState);
    }
    return false;
  }

  @Override
  public String system() {
    return "postgresql";
  }
}
