package com.nuvio.tv.core.player.dvmkv;

import androidx.media3.common.C;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;

/**
 * Utility methods for parsing DTS frames, vendored and extended for DTS-HD and DTS:X support.
 */
@UnstableApi
public final class DtsUtil {

  private static final int CORE_HEADER_BYTES = 10;

  /**
   * Returns the DTS MIME type of the given sample.
   *
   * @param data The sample data.
   * @return The DTS MIME type.
   */
  public static String getDtsAudioMimeType(byte[] data) {
    switch (frameTypeAt(data, 0)) {
      case androidx.media3.extractor.DtsUtil.FRAME_TYPE_CORE:
        if (data.length < CORE_HEADER_BYTES) {
          return MimeTypes.AUDIO_DTS;
        }
        int coreSize = androidx.media3.extractor.DtsUtil.getDtsFrameSize(data);
        return coreSize != C.LENGTH_UNSET && extensionFollows(data, coreSize)
            ? MimeTypes.AUDIO_DTS_HD
            : MimeTypes.AUDIO_DTS;
      case androidx.media3.extractor.DtsUtil.FRAME_TYPE_EXTENSION_SUBSTREAM:
        return MimeTypes.AUDIO_DTS_HD;
      case androidx.media3.extractor.DtsUtil.FRAME_TYPE_UHD_SYNC:
      case androidx.media3.extractor.DtsUtil.FRAME_TYPE_UHD_NON_SYNC:
        return MimeTypes.AUDIO_DTS_X;
      default:
        return MimeTypes.AUDIO_DTS;
    }
  }

  /**
   * The extension starts on a 32-bit boundary, so up to three zero bytes can come between it and
   * the core frame (ETSI TS 102 114, figure 7-5). Some files leave them out.
   */
  private static boolean extensionFollows(byte[] data, int coreSize) {
    int extension = androidx.media3.extractor.DtsUtil.FRAME_TYPE_EXTENSION_SUBSTREAM;
    if (frameTypeAt(data, coreSize) == extension) {
      return true;
    }
    int aligned = (coreSize + 3) & ~3;
    if (frameTypeAt(data, aligned) != extension) {
      return false;
    }
    for (int i = coreSize; i < aligned; i++) {
      if (data[i] != 0) {
        return false;
      }
    }
    return true;
  }

  static int frameTypeAt(byte[] data, int offset) {
    if (offset < 0 || data.length - offset < 4) {
      return androidx.media3.extractor.DtsUtil.FRAME_TYPE_UNKNOWN;
    }
    int word = (data[offset] & 0xFF) << 24 | (data[offset + 1] & 0xFF) << 16
        | (data[offset + 2] & 0xFF) << 8 | (data[offset + 3] & 0xFF);
    return androidx.media3.extractor.DtsUtil.getFrameType(word);
  }

  private DtsUtil() {}
}
