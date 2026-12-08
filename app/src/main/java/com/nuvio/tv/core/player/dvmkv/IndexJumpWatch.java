package com.nuvio.tv.core.player.dvmkv;

import androidx.media3.common.C;

/**
 * Tells the data source that its next open is the extractor's jump to the far end of the file for
 * the index, and tells the extractor when that open was given up early. The extractor and the
 * data source of one load run on the same loading thread.
 */
public final class IndexJumpWatch {

  private static final ThreadLocal<long[]> STATE =
      ThreadLocal.withInitial(() -> new long[] {C.INDEX_UNSET, C.INDEX_UNSET});

  private IndexJumpWatch() {}

  public static void expect(long position) {
    long[] state = STATE.get();
    state[0] = position;
    state[1] = C.INDEX_UNSET;
  }

  /** True once if {@code position} is the jump the extractor just asked for. */
  public static boolean takeExpected(long position) {
    long[] state = STATE.get();
    boolean expected = state[0] != C.INDEX_UNSET && state[0] == position;
    state[0] = C.INDEX_UNSET;
    return expected;
  }

  public static void gaveUp(long position) {
    STATE.get()[1] = position;
  }

  public static boolean takeGaveUp(long position) {
    long[] state = STATE.get();
    boolean gaveUp = state[1] != C.INDEX_UNSET && state[1] == position;
    state[1] = C.INDEX_UNSET;
    return gaveUp;
  }
}
