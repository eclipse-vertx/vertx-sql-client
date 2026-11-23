/*
 * Copyright (C) 2018 Julien Viet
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
package io.vertx.pgclient.impl.codec;

import io.netty.buffer.ByteBuf;
import io.vertx.core.VertxException;
import io.vertx.pgclient.ChannelBinding;
import io.vertx.pgclient.impl.PgDatabaseMetadata;
import io.vertx.pgclient.impl.PgSocketConnection;
import io.vertx.pgclient.impl.auth.scram.ScramAuthentication;
import io.vertx.pgclient.impl.auth.scram.ScramSession;
import io.vertx.sqlclient.codec.CommandResponse;
import io.vertx.sqlclient.spi.connection.Connection;
import io.vertx.sqlclient.spi.protocol.InitCommand;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

class InitPgCommandMessage extends PgCommandMessage<Connection, InitCommand> {

  private PgEncoder encoder;
  private String encoding;
  private ScramSession scramSession;
  private boolean scramSha256Plus;
  private boolean scramServerSignatureVerified;

  InitPgCommandMessage(InitCommand cmd) {
    super(cmd);
  }

  @Override
  void encode(PgEncoder encoder) {
    this.encoder = encoder;
    encoder.writeStartupMessage(new StartupMessage(cmd.username(), cmd.database(), cmd.properties()));
  }

  void handleAuthenticationMD5Password(byte[] salt) {
    encoder.writePasswordMessage(new PasswordMessage(cmd.username(), cmd.password(), salt));
    encoder.flush();
  }

  void handleAuthenticationClearTextPassword() {
    encoder.writePasswordMessage(new PasswordMessage(cmd.username(), cmd.password(), null));
    encoder.flush();
  }

  void handleAuthenticationSasl(ByteBuf in) {
    ScramAuthentication scramAuth = ScramAuthentication.INSTANCE;
    if (scramAuth == null) {
      // This will close the connection
      throw new VertxException("Scram authentication not supported, missing com.ongres.scram:scram-client on the class/module path");
    }
    PgSocketConnection pgSocketConn = (PgSocketConnection) cmd.connection().unwrap();
    scramSession = scramAuth.session(cmd.username(), cmd.password().toCharArray(), pgSocketConn.channelBinding());
    scramSha256Plus = false;
    scramServerSignatureVerified = false;
    try {
      ScramClientInitialMessage message = scramSession.createInitialSaslMessage(in, encoder.channelHandlerContext());
      scramSha256Plus = "SCRAM-SHA-256-PLUS".equals(message.mechanism);
      if (requiresChannelBinding() && !scramSha256Plus) {
        failAuthentication(channelBindingRequired("the server did not select SCRAM-SHA-256-PLUS"));
        return;
      }
      encoder.writeScramClientInitialMessage(message);
      encoder.flush();
    } catch (RuntimeException e) {
      failAuthentication(e);
    }
  }

  void handleAuthenticationSaslContinue(ByteBuf in) {
    if (requiresChannelBinding() && !scramSha256Plus) {
      failAuthentication(channelBindingRequired("the server continued an unverified SCRAM exchange"));
      return;
    }
    try {
      encoder.writeScramClientFinalMessage(new ScramClientFinalMessage(scramSession.receiveServerFirstMessage(in)));
      encoder.flush();
    } catch (RuntimeException e) {
      failAuthentication(e);
    }
  }

  void handleAuthenticationSaslFinal(ByteBuf in) {
    if (requiresChannelBinding() && !scramSha256Plus) {
      failAuthentication(channelBindingRequired("the server completed an unverified SCRAM exchange"));
      return;
    }
    try {
      scramSession.checkServerFinalMessage(in);
      scramServerSignatureVerified = true;
    } catch (RuntimeException e) {
      failAuthentication(e);
    }
  }

  void handleAuthenticationOk() {
    if (requiresChannelBinding() && (!scramSha256Plus || !scramServerSignatureVerified)) {
      failAuthentication(channelBindingRequired("SCRAM-SHA-256-PLUS authentication was not verified"));
    }
  }

  boolean requiresChannelBinding() {
    return ((PgSocketConnection) cmd.connection().unwrap()).channelBinding() == ChannelBinding.REQUIRE;
  }

  void rejectAuthentication(String reason) {
    failAuthentication(channelBindingRequired(reason));
  }

  private void failAuthentication(RuntimeException error) {
    decoder.fireCommandResponse(CommandResponse.failure(error));
    // If the frontend does not support the authentication method requested by the server,
    // then it should immediately close the connection.
    // See https://www.postgresql.org/docs/current/protocol-flow.html
    encoder.close();
  }

  private VertxException channelBindingRequired(String reason) {
    return new VertxException("Channel binding is required but " + reason);
  }

  @Override
  public void handleParameterStatus(String key, String value) {
    if(key.equals("client_encoding")) {
      encoding = value;
    }
    if(key.equals("server_version")) {
      ((PgSocketConnection)cmd.connection()).dbMetaData = new PgDatabaseMetadata(value);
    }
  }

  @Override
  public void handleBackendKeyData(int processId, int secretKey) {
    ((PgSocketConnection)cmd.connection()).processId = processId;
    ((PgSocketConnection)cmd.connection()).secretKey = secretKey;
  }

  @Override
  public void handleErrorResponse(ErrorResponse errorResponse) {
    decoder.fireCommandResponse(CommandResponse.failure(errorResponse.toException()));
  }

  @Override
  public void handleReadyForQuery() {
    // The final phase before returning the connection
    // We should make sure we are supporting only UTF8
    // https://www.postgresql.org/docs/9.5/static/multibyte.html#MULTIBYTE-CHARSET-SUPPORTED
    Charset cs = null;
    try {
      cs = Charset.forName(encoding);
    } catch (Exception ignore) {
    }
    CommandResponse<Connection> fut;
    if (cs == null || !cs.equals(StandardCharsets.UTF_8)) {
      fut = CommandResponse.failure(encoding + " is not supported in the client only UTF8");
    } else {
      fut = CommandResponse.success(cmd.connection());
    }
    decoder.fireCommandResponse(fut);
  }
}
