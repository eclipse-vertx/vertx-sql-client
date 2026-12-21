/*
 * Copyright (c) 2011-2019 Contributors to the Eclipse Foundation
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
import io.vertx.core.buffer.Buffer;
import io.vertx.core.internal.logging.Logger;
import io.vertx.core.internal.logging.LoggerFactory;
import io.vertx.mysqlclient.impl.command.AuthenticationCommandBase;
import io.vertx.mysqlclient.impl.util.BufferUtils;
import io.vertx.mysqlclient.impl.util.CachingSha2Authenticator;
import io.vertx.mysqlclient.impl.util.Native41Authenticator;
import io.vertx.mysqlclient.impl.util.RsaPublicKeyEncryptor;
import io.vertx.sqlclient.codec.CommandResponse;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;

abstract class AuthenticationMySQLCommandBase<R, C extends AuthenticationCommandBase<R>> extends MySQLCommand<R, C> {

  private static final Logger LOGGER = LoggerFactory.getLogger(AuthenticationMySQLCommandBase.class);
  private static final String CLEAR_PASSWORD_WARNING = "The password is sent in clear text over a connection that is not secure because the MYSQL_CLEAR_PASSWORD authentication plugin is set in the connect options. "
    + "Set MySQLConnectOptions#setAllowCleartextPassword to true to confirm this is intended, it will be required in a future version.";

  protected static final int NONCE_LENGTH = 20;
  protected static final int AUTH_SWITCH_REQUEST_STATUS_FLAG = 0xFE;

  protected static final int AUTH_MORE_DATA_STATUS_FLAG = 0x01;
  protected static final int AUTH_PUBLIC_KEY_REQUEST_FLAG = 0x02;
  protected static final int FAST_AUTH_STATUS_FLAG = 0x03;
  protected static final int FULL_AUTHENTICATION_STATUS_FLAG = 0x04;

  protected byte[] authPluginData;

  private boolean isWaitingForRsaPublicKey = false;

  AuthenticationMySQLCommandBase(C cmd) {
    super(cmd);
  }

  /**
   * Scrambles the {@code password} with the {@code nonce} as specified by the authentication plugin.
   *
   * @return the authentication response, or {@code null} if the plugin is not supported
   */
  protected static byte[] encodeAuthResponse(String authPluginName, String password, byte[] nonce) {
    byte[] passwordBytes = password.getBytes(StandardCharsets.UTF_8);
    switch (authPluginName) {
      case "mysql_native_password":
        return Native41Authenticator.encode(passwordBytes, nonce);
      case "caching_sha2_password":
        return CachingSha2Authenticator.encode(passwordBytes, nonce);
      case "mysql_clear_password":
        return Arrays.copyOf(passwordBytes, passwordBytes.length + 1);
      default:
        return null;
    }
  }

  /**
   * Checks that the password can be sent in clear text with the {@code mysql_clear_password} plugin: the connection
   * must use TLS or a Unix domain socket, unless {@code allowCleartextPassword} is set in the connect options.
   * <p>
   * Selecting the plugin in the connect options allows it as well, with a warning the first time for a connection
   * factory and a debug message afterward.
   * <p>
   * Otherwise, the command is failed and the connection is closed.
   * <p>
   * An empty {@code password} is always allowed, since nothing is disclosed.
   *
   * @return {@code false} if the command has been failed
   */
  protected final boolean checkClearPasswordAllowed(String password) {
    if (password.isEmpty() || encoder.socketConnection.isSsl() || encoder.socketConnection.isUsingDomainSocket() || encoder.socketConnection.allowCleartextPassword()) {
      return true;
    }
    if (encoder.clearPasswordPluginSelected) {
      if (encoder.socketConnection.clearPasswordWarned().compareAndSet(false, true)) {
        LOGGER.warn(CLEAR_PASSWORD_WARNING);
      } else if (LOGGER.isDebugEnabled()) {
        LOGGER.debug(CLEAR_PASSWORD_WARNING);
      }
      return true;
    }
    encoder.fireCommandResponse(CommandResponse.failure(new IllegalStateException("The server requested the mysql_clear_password authentication method but the connection is not secure. "
      + "The password is sent in clear text only over TLS or a Unix domain socket, or when MySQLConnectOptions#setAllowCleartextPassword is set to true.")));
    encoder.chctx.close();
    return false;
  }

  /**
   * Reads the plugin data of an auth switch request: a nonce stored in {@link #authPluginData} for the plugins that
   * scramble the password, nothing for the others.
   * <p>
   * When the server sent less plugin data than a nonce, or requests a clear text password that
   * {@link #checkClearPasswordAllowed(String) cannot be sent}, the command is failed and the connection is closed.
   *
   * @return {@code false} if the command has been failed
   */
  protected final boolean readAuthSwitchPluginData(String authPluginName, String password, ByteBuf payload) {
    switch (authPluginName) {
      case "mysql_native_password":
      case "caching_sha2_password":
        if (payload.readableBytes() < NONCE_LENGTH) {
          encoder.fireCommandResponse(CommandResponse.failure(new IllegalStateException("Invalid auth switch request: expected " + NONCE_LENGTH + " bytes of plugin data but received " + payload.readableBytes())));
          encoder.chctx.close();
          return false;
        }
        authPluginData = new byte[NONCE_LENGTH];
        payload.readBytes(authPluginData);
        return true;
      case "mysql_clear_password":
        return checkClearPasswordAllowed(password);
      default:
        return true;
    }
  }

  protected final void handleAuthMoreData(byte[] password, ByteBuf payload) {
    payload.skipBytes(1); // skip the status flag
    if (isWaitingForRsaPublicKey){
      String serverRsaPublicKey = readRestOfPacketString(payload, StandardCharsets.UTF_8);
      sendEncryptedPasswordWithServerRsaPublicKey(password, serverRsaPublicKey);
    } else {
      byte flag = payload.readByte();
      if (flag == FULL_AUTHENTICATION_STATUS_FLAG) {
        if (encoder.socketConnection.isSsl() || encoder.socketConnection.isUsingDomainSocket()) {
          // send the non-scrambled password directly since it's on a secure connection
          int nonScrambledPasswordPacketLength = password.length + 1;
          ByteBuf nonScrambledPasswordPacket = allocateBuffer(nonScrambledPasswordPacketLength + 4);
          nonScrambledPasswordPacket.writeMediumLE(nonScrambledPasswordPacketLength);
          nonScrambledPasswordPacket.writeByte(sequenceId);
          nonScrambledPasswordPacket.writeBytes(password);
          nonScrambledPasswordPacket.writeByte(0x00); // end with a 0x00
          sendNonSplitPacket(nonScrambledPasswordPacket);
        } else {
          // use server Public Key to encrypt password
          Buffer serverRsaPublicKey = cmd.serverRsaPublicKey();
          if (serverRsaPublicKey == null) {
            // send a public key request
            isWaitingForRsaPublicKey = true;
            ByteBuf rsaPublicKeyRequest = allocateBuffer(5);
            rsaPublicKeyRequest.writeMediumLE(1);
            rsaPublicKeyRequest.writeByte(sequenceId);
            rsaPublicKeyRequest.writeByte(AUTH_PUBLIC_KEY_REQUEST_FLAG);
            sendNonSplitPacket(rsaPublicKeyRequest);
          } else {
            // send encrypted password
            sendEncryptedPasswordWithServerRsaPublicKey(password, serverRsaPublicKey.toString());
          }
        }
      } else if (flag == FAST_AUTH_STATUS_FLAG) {
        // fast auth success
      } else {
        encoder.fireCommandResponse(CommandResponse.failure(new UnsupportedOperationException("Unsupported flag for AuthMoreData : " + flag)));
      }
    }
  }

  protected final void sendEncryptedPasswordWithServerRsaPublicKey(byte[] password, String serverRsaPublicKeyContent) {
    byte[] encryptedPassword;
    try {
      byte[] passwordInput = Arrays.copyOf(password, password.length + 1); // need to append 0x00(NULL) to the password
      encryptedPassword = RsaPublicKeyEncryptor.encrypt(passwordInput, authPluginData, serverRsaPublicKeyContent);
    } catch (Exception e) {
      encoder.fireCommandResponse(CommandResponse.failure(e));
      return;
    }
    sendBytesAsPacket(encryptedPassword);
  }

  protected final void encodeConnectionAttributes(Map<String, String> clientConnectionAttributes, ByteBuf packet) {
    ByteBuf kv = null;
    try {
      kv = allocateBuffer();
      for (Map.Entry<String, String> attribute : clientConnectionAttributes.entrySet()) {
        BufferUtils.writeLengthEncodedString(kv, attribute.getKey(), StandardCharsets.UTF_8);
        BufferUtils.writeLengthEncodedString(kv, attribute.getValue(), StandardCharsets.UTF_8);
      }
      BufferUtils.writeLengthEncodedInteger(packet, kv.readableBytes());
      packet.writeBytes(kv);
    } finally {
      if (kv != null) {
        kv.release();
      }
    }
  }
}
