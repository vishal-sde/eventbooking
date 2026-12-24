package com.eventbooking.service;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class ImageServiceTest {

    private static byte[] bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) out[i] = (byte) values[i];
        return out;
    }

    @Test
    void recognisesJpegPngAndWebpByContent() {
        assertThat(ImageService.detectType(bytes(0xFF, 0xD8, 0xFF, 0xE0, 0, 0x10))).isEqualTo("image/jpeg");
        assertThat(ImageService.detectType(bytes(0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0))).isEqualTo("image/png");
        assertThat(ImageService.detectType(bytes('R', 'I', 'F', 'F', 1, 2, 3, 4, 'W', 'E', 'B', 'P', 'V'))).isEqualTo("image/webp");
    }

    @Test
    void refusesSvgGifHtmlAndJunk() {
        assertThat(ImageService.detectType("<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>"
                .getBytes(StandardCharsets.UTF_8))).isNull();
        assertThat(ImageService.detectType("GIF89a....".getBytes(StandardCharsets.US_ASCII))).isNull();
        assertThat(ImageService.detectType("<html>".getBytes(StandardCharsets.US_ASCII))).isNull();
        assertThat(ImageService.detectType(bytes('R', 'I', 'F', 'F', 1, 2, 3, 4, 'W', 'A', 'V', 'E'))).isNull();
        assertThat(ImageService.detectType(new byte[0])).isNull();
    }
}
