package com.dummyfiller;

import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Random;
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/** 더미 파일 쓰기. 안드로이드에 의존하지 않는다. */
final class Filler {
    private static final int CHUNK = 1 << 20;
    private static final int MIN_CHUNK = 4096;
    volatile boolean cancelled;

    /**
     * @param zero  true면 0으로, false면 랜덤 데이터로 채움
     * @param size  쓸 크기(바이트). 남길 용량 방식이면 Long.MAX_VALUE
     * @param keep  남길 용량(바이트). 크기 지정 방식이면 0
     * @param free  현재 남은 공간
     * @return 실제로 쓴 바이트
     */
    long write(FileOutputStream target, boolean zero, long size, long keep,
               LongSupplier free, LongConsumer progress)
            throws IOException {
        byte[] buf = new byte[CHUNK];
        if (!zero) new Random().nextBytes(buf);
        long written = 0;
        int chunk = CHUNK;
        try (FileOutputStream out = target) {
            while (!cancelled && written < size) {
                long n = Math.min(chunk, size - written);
                if (keep > 0) n = Math.min(n, free.getAsLong() - keep);
                if (n <= 0) break;
                try {
                    out.write(buf, 0, (int) n);
                } catch (IOException e) {
                    // 공간이 거의 없으면 더 작은 조각으로 끝까지 채운다
                    if (free.getAsLong() > 16L * CHUNK) throw e;
                    written = out.getChannel().size();
                    if (chunk <= MIN_CHUNK) break;
                    chunk /= 2;
                    continue;
                }
                written += n;
                progress.accept(written);
            }
            try { out.getFD().sync(); } catch (IOException ignored) { }
            return out.getChannel().size();
        }
    }
}
