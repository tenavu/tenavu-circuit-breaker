package com.tenavu.circuitbreaker.api.store;

import java.io.IOException;
import java.io.InvalidObjectException;
import java.io.ObjectInputStream;
import java.io.Serializable;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Objects;

/**
 * A fixed-size circular buffer of the last {@code capacity} call outcomes (failure/success), used to
 * evaluate the failure rate that drives the CLOSED-to-OPEN transition (ADR-001).
 *
 * <p>Outcomes are packed one bit per call in a {@code long[]} (1 = failure, 0 = success) rather than a
 * {@code boolean[]}, keeping the serialized payload small. Not a {@link BitSet}: Object Store v2
 * serializes the snapshot by reading its fields with reflection, and on Java 17 it cannot open
 * {@code BitSet}'s private fields (SW-443). A window written by 2.1.0, with a {@code BitSet} named
 * {@code outcomes}, is still read: see {@link #readObject}. A running {@code failureCount} is kept in sync
 * on every write, so the failure rate never requires rescanning the window: recording an outcome and
 * reading the rate are both O(1), which keeps the per-call overhead of the plugin negligible, and the
 * object is immediately usable after deserialization from a state store with no recomputation step.
 *
 * <p>Immutable: {@link #record(boolean)} returns a new instance rather than mutating this one, matching
 * the read-decide-write style of {@link CircuitStateStore#update}.
 */
public final class SlidingWindow implements Serializable {

  private static final long serialVersionUID = 1L;

  private long[] outcomeBits;
  private int capacity;
  private int writeIndex;
  private int filledCount;
  private int failureCount;

  private SlidingWindow(long[] outcomeBits, int capacity, int writeIndex, int filledCount, int failureCount) {
    this.outcomeBits = outcomeBits;
    this.capacity = capacity;
    this.writeIndex = writeIndex;
    this.filledCount = filledCount;
    this.failureCount = failureCount;
  }

  public static SlidingWindow empty(int capacity) {
    if (capacity <= 0) {
      throw new IllegalArgumentException("windowSize must be greater than zero, got " + capacity);
    }
    return new SlidingWindow(new long[words(capacity)], capacity, 0, 0, 0);
  }

  /**
   * Returns a new window with {@code isFailure} recorded as the most recent outcome, evicting the oldest
   * outcome once the window has wrapped around.
   */
  public SlidingWindow record(boolean isFailure) {
    long[] nextOutcomes = outcomeBits.clone();
    int nextFailureCount = failureCount;

    boolean wasWrapping = filledCount == capacity;
    if (wasWrapping && isSet(outcomeBits, writeIndex)) {
      nextFailureCount--;
    }

    set(nextOutcomes, writeIndex, isFailure);
    if (isFailure) {
      nextFailureCount++;
    }

    int nextWriteIndex = (writeIndex + 1) % capacity;
    int nextFilledCount = Math.min(filledCount + 1, capacity);

    return new SlidingWindow(nextOutcomes, capacity, nextWriteIndex, nextFilledCount, nextFailureCount);
  }

  public boolean hasMinimumCalls(int minimumCalls) {
    return filledCount >= minimumCalls;
  }

  /** Failure rate in the window, as a whole percentage (0-100). Zero when the window is empty. */
  public int failureRatePercent() {
    return filledCount == 0 ? 0 : (failureCount * 100) / filledCount;
  }

  public int getCapacity() {
    return capacity;
  }

  public int getFilledCount() {
    return filledCount;
  }

  public int getFailureCount() {
    return failureCount;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (!(o instanceof SlidingWindow)) {
      return false;
    }
    SlidingWindow that = (SlidingWindow) o;
    return capacity == that.capacity
        && writeIndex == that.writeIndex
        && filledCount == that.filledCount
        && failureCount == that.failureCount
        && Arrays.equals(outcomeBits, that.outcomeBits);
  }

  @Override
  public int hashCode() {
    return Objects.hash(Arrays.hashCode(outcomeBits), capacity, writeIndex, filledCount, failureCount);
  }

  private static int words(int capacity) {
    return (capacity + 63) / 64;
  }

  private static boolean isSet(long[] bits, int index) {
    return (bits[index >>> 6] & (1L << index)) != 0;
  }

  private static void set(long[] bits, int index, boolean value) {
    if (value) {
      bits[index >>> 6] |= 1L << index;
    } else {
      bits[index >>> 6] &= ~(1L << index);
    }
  }

  /**
   * Reads both forms of the window with Java serialization: this one ({@code outcomeBits}) and the one
   * 2.1.0 and earlier wrote ({@code outcomes}, a {@link BitSet}), so a state already in a persistent
   * store survives the upgrade.
   */
  private void readObject(ObjectInputStream in) throws IOException, ClassNotFoundException {
    ObjectInputStream.GetField fields = in.readFields();
    capacity = fields.get("capacity", 0);
    writeIndex = fields.get("writeIndex", 0);
    filledCount = fields.get("filledCount", 0);
    failureCount = fields.get("failureCount", 0);
    java.io.ObjectStreamClass stream = fields.getObjectStreamClass();
    if (stream.getField("outcomeBits") != null) {
      outcomeBits = (long[]) fields.get("outcomeBits", null);
    } else if (stream.getField("outcomes") != null) {
      BitSet old = (BitSet) fields.get("outcomes", null);
      outcomeBits = old == null || capacity <= 0 ? null : Arrays.copyOf(old.toLongArray(), words(capacity));
    }
    if (!isConsistent()) {
      throw new InvalidObjectException("Not a sliding window of the circuit breaker");
    }
  }

  /** The bits and the counters agree, so a window read from a store cannot break a later call. */
  private boolean isConsistent() {
    if (capacity <= 0 || outcomeBits == null || outcomeBits.length != words(capacity)
        || writeIndex < 0 || writeIndex >= capacity || filledCount < 0 || filledCount > capacity) {
      return false;
    }
    int bits = 0;
    for (long word : outcomeBits) {
      bits += Long.bitCount(word);
    }
    int lastWordBits = capacity % 64;
    boolean nothingPastCapacity = lastWordBits == 0
        || (outcomeBits[outcomeBits.length - 1] >>> lastWordBits) == 0;
    return nothingPastCapacity && bits == failureCount;
  }

  @Override
  public String toString() {
    return "SlidingWindow{filled=" + filledCount + "/" + capacity + ", failures=" + failureCount + "}";
  }
}
