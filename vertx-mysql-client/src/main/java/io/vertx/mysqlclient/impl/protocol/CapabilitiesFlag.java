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

package io.vertx.mysqlclient.impl.protocol;

/**
 * Values for the capabilities flag bitmask used by Client/Server Protocol.
 * More information can be found in <a href="https://dev.mysql.com/doc/internals/en/capability-flags.html">MySQL Internals Manual</a> and
 * <a href="https://dev.mysql.com/doc/dev/mysql-server/8.0.4/group__group__cs__capabilities__flags.html">MySQL Source Code Documentation</a>.
 */
public final class CapabilitiesFlag {
  /*
   The capability flags are used by the client and server to indicate which features they support and want to use.
   */
  public static final int CLIENT_LONG_PASSWORD = 0x00000001;
  public static final int CLIENT_FOUND_ROWS = 0x00000002;
  public static final int CLIENT_LONG_FLAG = 0x00000004;
  public static final int CLIENT_CONNECT_WITH_DB = 0x00000008;
  public static final int CLIENT_NO_SCHEMA = 0x00000010;
  public static final int CLIENT_COMPRESS = 0x00000020;
  public static final int CLIENT_ODBC = 0x00000040;
  public static final int CLIENT_LOCAL_FILES = 0x00000080;
  public static final int CLIENT_IGNORE_SPACE = 0x00000100;
  public static final int CLIENT_PROTOCOL_41 = 0x00000200;
  public static final int CLIENT_INTERACTIVE = 0x00000400;
  public static final int CLIENT_SSL = 0x00000800;
  public static final int CLIENT_IGNORE_SIGPIPE = 0x00001000;
  public static final int CLIENT_TRANSACTIONS = 0x00002000;
  public static final int CLIENT_MULTI_STATEMENTS = 0x00010000;
  public static final int CLIENT_MULTI_RESULTS = 0x00020000;
  public static final int CLIENT_PS_MULTI_RESULTS = 0x00040000;
  public static final int CLIENT_PLUGIN_AUTH = 0x00080000;
  public static final int CLIENT_CONNECT_ATTRS = 0x00100000;
  public static final int CLIENT_PLUGIN_AUTH_LENENC_CLIENT_DATA = 0x00200000;
  public static final int CLIENT_CAN_HANDLE_EXPIRED_PASSWORDS = 0x00400000;
  public static final int CLIENT_SESSION_TRACK = 0x00800000;
  public static final int CLIENT_DEPRECATE_EOF = 0x01000000;
  public static final int CLIENT_OPTIONAL_RESULTSET_METADATA = 0x02000000;
  public static final int CLIENT_REMEMBER_OPTIONS = 0x80000000;

  /*
    Deprecated flags
   */
  @Deprecated
  public static final int CLIENT_RESERVED = 0x00004000;
//  @Deprecated
  // CLIENT_RESERVED2
  public static final int CLIENT_SECURE_CONNECTION = 0x00008000;
  @Deprecated
  public static final int CLIENT_VERIFY_SERVER_CERT = 0x40000000;

  /*
    CLIENT_LOCAL_FILES is deliberately not part of this set: it lets the server ask the client to send
    the content of an arbitrary local file. It is added per connection only when
    MySQLConnectOptions#setLocalInfileDirectory has been configured.
   */
  public static final int CLIENT_SUPPORTED_CAPABILITIES_FLAGS = (
    CLIENT_PLUGIN_AUTH
      | CLIENT_LONG_PASSWORD
      | CLIENT_LONG_FLAG
      | CLIENT_PLUGIN_AUTH_LENENC_CLIENT_DATA
      | CLIENT_SECURE_CONNECTION
      | CLIENT_PROTOCOL_41
      | CLIENT_TRANSACTIONS
      | CLIENT_MULTI_STATEMENTS
      | CLIENT_MULTI_RESULTS
      | CLIENT_PS_MULTI_RESULTS
  );
}
