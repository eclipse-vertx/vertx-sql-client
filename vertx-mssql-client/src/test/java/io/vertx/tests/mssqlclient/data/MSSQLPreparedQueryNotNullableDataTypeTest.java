/*
 * Copyright (c) 2011-2022 Contributors to the Eclipse Foundation
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0, or the Apache License, Version 2.0
 * which is available at https://www.apache.org/licenses/LICENSE-2.0.
 *
 * SPDX-License-Identifier: EPL-2.0 OR Apache-2.0
 */

package io.vertx.tests.mssqlclient.data;

import io.vertx.core.buffer.Buffer;
import io.vertx.ext.unit.Async;
import io.vertx.ext.unit.TestContext;
import io.vertx.ext.unit.junit.VertxUnitRunner;
import io.vertx.sqlclient.Row;
import io.vertx.sqlclient.Tuple;
import io.vertx.tests.sqlclient.ColumnChecker;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.math.BigDecimal;
import java.time.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

@RunWith(VertxUnitRunner.class)
public class MSSQLPreparedQueryNotNullableDataTypeTest extends MSSQLNotNullableDataTypeTestBase {

  @Test
  public void testEncodeTinyInt(TestContext ctx) {
    testEncodeNumber(ctx, "test_tinyint", (short) 255);
  }

  @Test
  public void testEncodeSmallInt(TestContext ctx) {
    testEncodeNumber(ctx, "test_smallint", (short) -32768);
  }

  @Test
  public void testEncodeInt(TestContext ctx) {
    testEncodeNumber(ctx, "test_int", -2147483648);
  }

  @Test
  public void testEncodeBigInt(TestContext ctx) {
    testEncodeNumber(ctx, "test_bigint", -9223372036854775808L);
  }

  @Test
  public void testEncodeFloat4(TestContext ctx) {
    testEncodeNumber(ctx, "test_float_4", (float) -3.40282E38);
  }

  @Test
  public void testEncodeFloat8(TestContext ctx) {
    testEncodeNumber(ctx, "test_float_8", -1.7976931348623157E308);
  }

  @Test
  public void testEncodeNumeric(TestContext ctx) {
    testEncodeNumber(ctx, "test_numeric", new BigDecimal("-123.13"));
  }

  @Test
  public void testEncodeDecimal(TestContext ctx) {
    testEncodeNumber(ctx, "test_decimal", new BigDecimal("123456789"));
  }

  @Test
  public void testEncodeDecimalWithNegativeScale(TestContext ctx) {
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_decimal", new BigDecimal("1500").stripTrailingZeros(), row -> {
      checkNumber(row, "test_decimal", new BigDecimal("1500"));
    });
  }

  @Test
  public void testEncodeNegativeDecimalWithNegativeScale(TestContext ctx) {
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_decimal", new BigDecimal("-1500").stripTrailingZeros(), row -> {
      checkNumber(row, "test_decimal", new BigDecimal("-1500"));
    });
  }

  @Test
  public void testEncodeBit(TestContext ctx) {
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_boolean", false, row -> {
      ColumnChecker.checkColumn(0, "test_boolean")
        .returns(Tuple::getValue, Row::getValue, false)
        .returns(Tuple::getBoolean, Row::getBoolean, false)
        .returns(Boolean.class, false)
        .forRow(row);
    });
  }

  @Test
  public void testEncodeChar(TestContext ctx) {
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_char", "chartest", row -> {
      ColumnChecker.checkColumn(0, "test_char")
        .returns(Tuple::getValue, Row::getValue, "chartest")
        .returns(Tuple::getString, Row::getString, "chartest")
        .returns(String.class, "chartest")
        .forRow(row);
    });
  }

  @Test
  public void testEncodeVarChar(TestContext ctx) {
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_varchar", "testedvarchar", row -> {
      ColumnChecker.checkColumn(0, "test_varchar")
        .returns(Tuple::getValue, Row::getValue, "testedvarchar")
        .returns(Tuple::getString, Row::getString, "testedvarchar")
        .returns(String.class, "testedvarchar")
        .forRow(row);
    });
  }

  @Test
  public void testEncodeVarCharMax(TestContext ctx) {
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_varchar_max", "testedvarchar", row -> {
      ColumnChecker.checkColumn(0, "test_varchar_max")
        .returns(Tuple::getValue, Row::getValue, "testedvarchar")
        .returns(Tuple::getString, Row::getString, "testedvarchar")
        .returns(String.class, "testedvarchar")
        .forRow(row);
    });
  }

  @Test
  public void testEncodeText(TestContext ctx) {
    String bigString = createBigString(false);
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_text", bigString, row -> {
      ColumnChecker.checkColumn(0, "test_text")
        .returns(Tuple::getValue, Row::getValue, bigString)
        .returns(Tuple::getString, Row::getString, bigString)
        .returns(String.class, bigString)
        .forRow(row);
    });
  }

  private static String createBigString(boolean withNonLatinCharacters) {
    StringBuilder sb = new StringBuilder(10000);
    while (sb.length() < 10000) {
      sb.append("ae $ \u20AC iou y \u00E9\u00E8 %\u00FB* <> '");
      if (withNonLatinCharacters) {
        sb.append(" \u30D5\u30EC\u30FC\u30E0\u30EF\u30FC\u30AF\u306E\u30D9\u30F3\u30C1\u30DE\u30FC\u30AF ");
      }
    }
    return sb.toString();
  }

  @Test
  public void testEncodeNText(TestContext ctx) {
    String bigString = createBigString(true);
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_ntext", bigString, row -> {
      ColumnChecker.checkColumn(0, "test_ntext")
        .returns(Tuple::getValue, Row::getValue, bigString)
        .returns(Tuple::getString, Row::getString, bigString)
        .returns(String.class, bigString)
        .forRow(row);
    });
  }

  @Test
  public void testEncodeDate(TestContext ctx) {
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_date", LocalDate.of(1999, 12, 31), row -> {
      ColumnChecker.checkColumn(0, "test_date")
        .returns(Tuple::getValue, Row::getValue, LocalDate.of(1999, 12, 31))
        .returns(Tuple::getLocalDate, Row::getLocalDate, LocalDate.of(1999, 12, 31))
        .returns(LocalDate.class, LocalDate.of(1999, 12, 31))
        .forRow(row);
    });
  }

  @Test
  public void testEncodeTime(TestContext ctx) {
    testEncodeTime(ctx, LocalTime.now());
  }

  @Test
  public void testEncodeTimeRounding(TestContext ctx) {
    long[] nanosOfDay = {
      0L,
      49L,
      499L,
      500L,
      45_296_123_456_400L,
      45_296_123_456_499L,
      45_296_123_456_500L,
      45_296_123_456_999L,
      86_399_999_999_000L,
      86_399_999_999_499L,
      86_399_999_999_500L,
      86_399_999_999_999L
    };
    for (long nanoOfDay : nanosOfDay) {
      testEncodeTime(ctx, LocalTime.ofNanoOfDay(nanoOfDay));
    }
  }

  private void testEncodeTime(TestContext ctx, LocalTime value) {
    long hundredsOfNanos = value.toNanoOfDay() / 100;
    long microsOfDay = Math.min((hundredsOfNanos + 5) / 10, 86_399_999_999L);

    LocalTime expected = LocalTime.ofNanoOfDay(1_000 * microsOfDay);

    Async async = ctx.async();
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_time", value, row -> {
      ColumnChecker.checkColumn(0, "test_time")
        .returns(Tuple::getValue, Row::getValue, expected)
        .returns(Tuple::getLocalTime, Row::getLocalTime, expected)
        .returns(LocalTime.class, expected)
        .forRow(row);
      async.complete();
    });
    async.awaitSuccess();
  }

  @Test
  public void testEncodeSmallDateTime(TestContext ctx) {
    testEncodeSmallDateTime(ctx, LocalDateTime.now());
  }

  @Test
  public void testEncodeSmallDateTimeRounding(TestContext ctx) {
    LocalDate date = LocalDate.of(2026, 12, 11);
    LocalTime[] times = {
      LocalTime.of(0, 0, 0),
      LocalTime.of(12, 34, 0),
      LocalTime.of(12, 34, 29),
      LocalTime.of(12, 34, 29, 999_999_900),
      LocalTime.of(12, 34, 29, 999_999_999),
      LocalTime.of(12, 34, 30),
      LocalTime.of(12, 34, 59, 999_999_999),
      LocalTime.of(12, 59, 29, 999_999_999),
      LocalTime.of(12, 59, 30),
      LocalTime.of(23, 59, 29, 999_999_999),
      LocalTime.of(23, 59, 30),
      LocalTime.of(23, 59, 59, 999_999_999)
    };
    for (LocalTime time : times) {
      testEncodeSmallDateTime(ctx, date.atTime(time));
    }
  }

  private void testEncodeSmallDateTime(TestContext ctx, LocalDateTime value) {
    long hundredsOfNanos = value.toLocalTime().toNanoOfDay() / 100;
    long minutesOfDay = (hundredsOfNanos + 300_000_000) / 600_000_000;

    LocalDateTime expected = value.toLocalDate().atStartOfDay().plusMinutes(minutesOfDay);

    Async async = ctx.async();
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_smalldatetime", value, row -> {
      ColumnChecker.checkColumn(0, "test_smalldatetime")
        .returns(Tuple::getValue, Row::getValue, expected)
        .returns(Tuple::getLocalDateTime, Row::getLocalDateTime, expected)
        .returns(Tuple::getLocalDate, Row::getLocalDate, expected.toLocalDate())
        .returns(Tuple::getLocalTime, Row::getLocalTime, expected.toLocalTime())
        .returns(LocalDateTime.class, expected)
        .forRow(row);
      async.complete();
    });
    async.awaitSuccess();
  }

  @Test
  public void testEncodeDateTime(TestContext ctx) {
    testEncodeDateTime(ctx, LocalDateTime.now());
  }

  @Test
  public void testEncodeDateTimeRounding(TestContext ctx) {
    LocalDate date = LocalDate.of(2026, 12, 11);
    long[] nanosOfDay = {
      0L,
      1_666_600L,
      1_666_699L,
      1_666_700L,
      4_999_999L,
      5_000_000L,
      8_333_300L,
      8_333_399L,
      8_333_400L,
      67_573_641_666_602L,
      67_573_641_666_610L,
      67_573_641_666_667L,
      67_573_641_666_699L,
      67_573_641_666_700L,
      86_399_998_333_399L,
      86_399_998_333_400L,
      86_399_999_999_999L
    };
    for (long nanoOfDay : nanosOfDay) {
      testEncodeDateTime(ctx, date.atTime(LocalTime.ofNanoOfDay(nanoOfDay)));
    }
  }

  private void testEncodeDateTime(TestContext ctx, LocalDateTime value) {
    long hundredsOfNanos = value.toLocalTime().toNanoOfDay() / 100;
    long ticks = (3 * hundredsOfNanos + 50_000) / 100_000;
    long millisOfDay = (20 * ticks + 3) / 6;

    LocalDateTime expected = value.toLocalDate().atStartOfDay().plus(Duration.ofMillis(millisOfDay));

    Async async = ctx.async();
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_datetime", value, row -> {
      ColumnChecker.checkColumn(0, "test_datetime")
        .returns(Tuple::getValue, Row::getValue, expected)
        .returns(Tuple::getLocalDateTime, Row::getLocalDateTime, expected)
        .returns(Tuple::getLocalDate, Row::getLocalDate, expected.toLocalDate())
        .returns(Tuple::getLocalTime, Row::getLocalTime, expected.toLocalTime())
        .returns(LocalDateTime.class, expected)
        .forRow(row);
      async.complete();
    });
    async.awaitSuccess();
  }

  @Test
  public void testEncodeDateTime2(TestContext ctx) {
    testEncodeDateTime2(ctx, LocalDateTime.now());
  }

  @Test
  public void testEncodeDateTime2EdgeCases(TestContext ctx) {
    LocalDateTime[] values = {
      LocalDateTime.of(1, 1, 1, 0, 0, 0, 0),
      LocalDateTime.of(1, 1, 1, 0, 0, 0, 100),
      LocalDateTime.of(1899, 12, 31, 23, 59, 59, 999_999_900),
      LocalDateTime.of(1900, 1, 1, 0, 0, 0, 0),
      LocalDateTime.of(2024, 2, 29, 12, 34, 56, 123_456_700),
      LocalDateTime.of(2024, 2, 29, 12, 34, 56, 123_456_749),
      LocalDateTime.of(2024, 2, 29, 12, 34, 56, 123_456_750),
      LocalDateTime.of(2024, 2, 29, 12, 34, 56, 123_456_799),
      LocalDateTime.of(2026, 12, 11, 23, 59, 59, 999_999_999),
      LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999_999_900),
      LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999_999_999)
    };
    for (LocalDateTime value : values) {
      testEncodeDateTime2(ctx, value);
    }
  }

  private void testEncodeDateTime2(TestContext ctx, LocalDateTime value) {
    LocalDateTime expected = value.withNano(value.getNano() / 100 * 100);

    Async async = ctx.async();
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_datetime2", value, row -> {
      ColumnChecker.checkColumn(0, "test_datetime2")
        .returns(Tuple::getValue, Row::getValue, expected)
        .returns(Tuple::getLocalDateTime, Row::getLocalDateTime, expected)
        .returns(Tuple::getLocalDate, Row::getLocalDate, expected.toLocalDate())
        .returns(Tuple::getLocalTime, Row::getLocalTime, expected.toLocalTime())
        .returns(LocalDateTime.class, expected)
        .forRow(row);
      async.complete();
    });
    async.awaitSuccess();
  }

  @Test
  public void testEncodeOffsetDateTime(TestContext ctx) {
    testEncodeOffsetDateTime(ctx, OffsetDateTime.now());
  }

  @Test
  public void testEncodeOffsetDateTimeEdgeCases(TestContext ctx) {
    LocalDate date = LocalDate.of(2026, 12, 11);
    ZoneOffset offset = ZoneOffset.ofHoursMinutes(-3, -15);
    OffsetDateTime[] values = {
      date.atTime(12, 34, 56, 123_454_900).atOffset(offset),
      date.atTime(12, 34, 56, 123_454_999).atOffset(offset),
      date.atTime(12, 34, 56, 123_455_000).atOffset(offset),
      date.atTime(23, 59, 59, 999_994_999).atOffset(offset),
      date.atTime(23, 59, 59, 999_995_000).atOffset(offset),
      date.atTime(20, 44, 59, 999_995_000).atOffset(offset),
      date.atTime(12, 34, 56, 123_450_000).atOffset(ZoneOffset.UTC),
      date.atTime(23, 59, 59, 999_995_000).atOffset(ZoneOffset.UTC),
      date.atTime(12, 34, 56, 123_450_000).atOffset(ZoneOffset.ofHoursMinutes(5, 45)),
      date.atTime(0, 30, 0, 0).atOffset(ZoneOffset.ofHours(14)),
      date.atTime(23, 30, 0, 0).atOffset(ZoneOffset.ofHours(-14)),
      LocalDateTime.of(1, 1, 1, 14, 0, 0, 0).atOffset(ZoneOffset.ofHours(14)),
      LocalDateTime.of(9999, 12, 31, 9, 59, 59, 999_990_000).atOffset(ZoneOffset.ofHours(-14))
    };
    for (OffsetDateTime value : values) {
      testEncodeOffsetDateTime(ctx, value);
    }
  }

  private void testEncodeOffsetDateTime(TestContext ctx, OffsetDateTime value) {
    long hundredsOfNanos = value.toLocalTime().toNanoOfDay() / 100;
    long tensOfMicrosOfDay = (hundredsOfNanos + 50) / 100;

    OffsetDateTime expected = value.toLocalDate().atStartOfDay().plusNanos(10_000 * tensOfMicrosOfDay).atOffset(value.getOffset());

    Async async = ctx.async();
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_datetimeoffset", value, row -> {
      ColumnChecker.checkColumn(0, "test_datetimeoffset")
        .returns(Tuple::getValue, Row::getValue, expected)
        .returns(Tuple::getOffsetDateTime, Row::getOffsetDateTime, expected)
        .returns(Tuple::getLocalDateTime, Row::getLocalDateTime, expected.toLocalDateTime())
        .returns(Tuple::getLocalDate, Row::getLocalDate, expected.toLocalDate())
        .returns(Tuple::getLocalTime, Row::getLocalTime, expected.toLocalTime())
        .returns(OffsetDateTime.class, expected)
        .forRow(row);
      async.complete();
    });
    async.awaitSuccess();
  }

  @Test
  public void testEncodeBinary(TestContext ctx) {
    String str = "john doe";
    Buffer param = Buffer.buffer(str);
    Buffer expected = Buffer.buffer(str).appendBytes(new byte[20 - str.length()]);
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_binary", param, row -> {
      ColumnChecker.checkColumn(0, "test_binary")
        .returns(Tuple::getValue, Row::getValue, expected)
        .returns(Tuple::getBuffer, Row::getBuffer, expected)
        .returns(Buffer.class, expected)
        .forRow(row);
    });
  }

  @Test
  public void testEncodeVarBinary(TestContext ctx) {
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_varbinary", Buffer.buffer("ninja plumber"), row -> {
      ColumnChecker.checkColumn(0, "test_varbinary")
        .returns(Tuple::getValue, Row::getValue, Buffer.buffer("ninja plumber"))
        .returns(Tuple::getBuffer, Row::getBuffer, Buffer.buffer("ninja plumber"))
        .returns(Buffer.class, Buffer.buffer("ninja plumber"))
        .forRow(row);
    });
  }

  @Test
  public void testEncodeVarBinaryMax(TestContext ctx) {
    byte[] bytes = new byte[15 * 1024];
    ThreadLocalRandom.current().nextBytes(bytes);
    Buffer buffer = Buffer.buffer(bytes);
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_varbinary_max", buffer, row -> {
      ColumnChecker.checkColumn(0, "test_varbinary_max")
        .returns(Tuple::getValue, Row::getValue, buffer)
        .returns(Tuple::getBuffer, Row::getBuffer, buffer)
        .returns(Buffer.class, buffer)
        .forRow(row);
    });
  }

  @Test
  public void testEncodeImage(TestContext ctx) {
    byte[] bytes = new byte[15 * 1024];
    ThreadLocalRandom.current().nextBytes(bytes);
    Buffer buffer = Buffer.buffer(bytes);
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_image", buffer, row -> {
      ColumnChecker.checkColumn(0, "test_image")
        .returns(Tuple::getValue, Row::getValue, buffer)
        .returns(Tuple::getBuffer, Row::getBuffer, buffer)
        .returns(Buffer.class, buffer)
        .forRow(row);
    });
  }

  @Test
  public void testEncodeMoney(TestContext ctx) {
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_money", "€12.1234", row -> {
      checkNumber(row, "test_money", new BigDecimal("12.1234"));
    });
  }

  @Test
  public void testEncodeSmallMoney(TestContext ctx) {
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", "test_smallmoney", "€12.12", row -> {
      checkNumber(row, "test_smallmoney", new BigDecimal("12.1200"));
    });
  }

  @Override
  protected void testDecodeValue(TestContext ctx, boolean isNull, String columnName, Consumer<Row> checker) {
    testPreparedQueryDecodeGeneric(ctx, "not_nullable_datatype", columnName, "1", checker);
  }

  private void testEncodeNumber(TestContext ctx, String columnName, Number value) {
    testPreparedQueryEncodeGeneric(ctx, "not_nullable_datatype", columnName, value, row -> {
      checkNumber(row, columnName, value);
    });
  }
}
