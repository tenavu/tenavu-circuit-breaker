package com.tenavu.circuitbreaker.api.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InvalidObjectException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The snapshot is what the persistent Object Store keeps. Object Store v2 serializes it by reading its
 * fields with reflection, and on Java 17 that cannot open a JDK class's private fields (SW-443: a
 * {@code java.util.BitSet} in the window made every call fail on CloudHub 2.0 with Object Store v2).
 * A snapshot written by 2.1.0 with Java serialization must still be read.
 */
class CircuitSnapshotSerializationTest {

  @Test
  void theSnapshotHoldsOnlyTypesAReflectiveSerializerCanRead() {
    List<String> refused = new ArrayList<>();
    walk(CircuitSnapshot.class, new HashSet<>(), refused);
    assertEquals(List.of(), refused, "fields a reflective serializer cannot open on Java 17");
  }

  @Test
  void aSnapshotWrittenBy210IsReadWithItsWindow() throws Exception {
    CircuitSnapshot old;
    try (InputStream in = getClass().getResourceAsStream("/store/circuit-snapshot-2.1.0.ser");
        ObjectInputStream objects = new ObjectInputStream(in)) {
      old = (CircuitSnapshot) objects.readObject();
    }
    // Written by 2.1.0: window of 5, outcomes failure, failure, success, failure, failure, failure.
    assertEquals(CircuitState.OPEN, old.getState());
    assertEquals(1797000000000L, old.getStateChangedAtEpochMs());
    SlidingWindow window = old.getWindow();
    assertEquals(5, window.getFilledCount());
    assertEquals(4, window.getFailureCount());
    assertEquals(80, window.failureRatePercent());
    // The next outcome evicts the oldest one still in the window, a failure.
    assertEquals(3, window.record(false).getFailureCount());
  }

  @Test
  void aSnapshotSurvivesJavaSerialization() throws Exception {
    SlidingWindow window = SlidingWindow.empty(70);
    for (int i = 0; i < 100; i++) {
      window = window.record(i % 3 == 0);
    }
    CircuitSnapshot snapshot = new CircuitSnapshot(CircuitState.HALF_OPEN, window, 42L, 1, 0);
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
      out.writeObject(snapshot);
    }
    try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
      CircuitSnapshot read = (CircuitSnapshot) in.readObject();
      assertEquals(snapshot.getWindow(), read.getWindow());
      assertEquals(snapshot.getWindow().getFailureCount(), read.getWindow().getFailureCount());
      assertEquals(snapshot.getState(), read.getState());
      assertEquals(70, read.getWindow().record(true).getFilledCount());
    }
  }

  @Test
  void aWindowWhoseCountersDisagreeWithItsBitsIsRefused() throws Exception {
    SlidingWindow window = SlidingWindow.empty(5).record(true).record(false);
    byte[] bytes = serialize(window);
    // The last int 1 in the stream is the low half of the window's one word of bits: 1 becomes 7,
    // three failures in the bits for a failureCount of one.
    byte[] broken = replaceLastInt(bytes, 1, 7);
    assertThrows(InvalidObjectException.class, () -> deserialize(broken));
  }

  @Test
  void aWindowWithItsWriteIndexOutsideIsRefused() throws Exception {
    SlidingWindow window = SlidingWindow.empty(5).record(true).record(false);
    // The ints are written in field-name order: capacity, failureCount, filledCount, writeIndex.
    byte[] broken = replaceLastInt(serialize(window), 2, 99);
    assertThrows(InvalidObjectException.class, () -> deserialize(broken));
  }

  private static byte[] serialize(Object value) throws Exception {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
      out.writeObject(value);
    }
    return bytes.toByteArray();
  }

  private static Object deserialize(byte[] bytes) throws Exception {
    try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
      return in.readObject();
    }
  }

  /** Replaces the last 4-byte big-endian occurrence of {@code from} with {@code to}. */
  private static byte[] replaceLastInt(byte[] bytes, int from, int to) {
    byte[] copy = bytes.clone();
    for (int i = copy.length - 4; i >= 0; i--) {
      int value = ((copy[i] & 0xff) << 24) | ((copy[i + 1] & 0xff) << 16) | ((copy[i + 2] & 0xff) << 8) | (copy[i + 3] & 0xff);
      if (value == from) {
        copy[i] = (byte) (to >>> 24);
        copy[i + 1] = (byte) (to >>> 16);
        copy[i + 2] = (byte) (to >>> 8);
        copy[i + 3] = (byte) to;
        return copy;
      }
    }
    throw new IllegalStateException("int " + from + " not found");
  }

  private static void walk(Class<?> type, Set<Class<?>> seen, List<String> refused) {
    if (!seen.add(type)) {
      return;
    }
    for (Field field : type.getDeclaredFields()) {
      if (Modifier.isStatic(field.getModifiers()) || Modifier.isTransient(field.getModifiers())) {
        continue;
      }
      Class<?> fieldType = field.getType();
      while (fieldType.isArray()) {
        fieldType = fieldType.getComponentType();
      }
      if (fieldType.isPrimitive() || fieldType == String.class || fieldType.isEnum()) {
        continue;
      }
      if (fieldType.getName().startsWith("com.tenavu.")) {
        walk(fieldType, seen, refused);
        continue;
      }
      refused.add(type.getSimpleName() + "." + field.getName() + ": " + fieldType.getName());
    }
  }
}
