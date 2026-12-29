/*
 * Copyright (c) 2026 LVGL Android Framework Contributors
 * SPDX-License-Identifier: MIT
 *
 * Minimal PNG writer for the host-side offscreen renderer.
 *
 * Hand-rolled so the render tool carries no image-library dependency: the
 * deflate stream uses stored (uncompressed) blocks, which every PNG decoder
 * accepts. The output is larger than an optimised PNG but the renderer's job is
 * to show pixels, not to ship them.
 */
#ifndef LVGL_RENDER_PNG_WRITER_H
#define LVGL_RENDER_PNG_WRITER_H

#include <cstdint>
#include <cstdio>
#include <cstring>
#include <vector>

namespace lvgl_render {

/* ---- Checksums ----------------------------------------------------------- */

inline uint32_t crc32(const uint8_t* data, size_t len) {
    static uint32_t table[256];
    static bool initialised = false;
    if (!initialised) {
        for (uint32_t i = 0; i < 256; ++i) {
            uint32_t c = i;
            for (int k = 0; k < 8; ++k) c = (c & 1) ? (0xEDB88320u ^ (c >> 1)) : (c >> 1);
            table[i] = c;
        }
        initialised = true;
    }
    uint32_t c = 0xFFFFFFFFu;
    for (size_t i = 0; i < len; ++i) c = table[(c ^ data[i]) & 0xFF] ^ (c >> 8);
    return c ^ 0xFFFFFFFFu;
}

inline uint32_t adler32(const uint8_t* data, size_t len) {
    uint32_t a = 1;
    uint32_t b = 0;
    for (size_t i = 0; i < len; ++i) {
        a = (a + data[i]) % 65521u;
        b = (b + a) % 65521u;
    }
    return (b << 16) | a;
}

/* ---- Byte helpers -------------------------------------------------------- */

inline void put_u32(std::vector<uint8_t>& out, uint32_t v) {
    out.push_back(static_cast<uint8_t>(v >> 24));
    out.push_back(static_cast<uint8_t>(v >> 16));
    out.push_back(static_cast<uint8_t>(v >> 8));
    out.push_back(static_cast<uint8_t>(v));
}

inline void write_chunk(std::FILE* f, const char* type, const std::vector<uint8_t>& data) {
    std::vector<uint8_t> head;
    put_u32(head, static_cast<uint32_t>(data.size()));
    std::fwrite(head.data(), 1, head.size(), f);
    std::fwrite(type, 1, 4, f);
    if (!data.empty()) std::fwrite(data.data(), 1, data.size(), f);

    std::vector<uint8_t> crc_input(type, type + 4);
    crc_input.insert(crc_input.end(), data.begin(), data.end());
    std::vector<uint8_t> crc;
    put_u32(crc, crc32(crc_input.data(), crc_input.size()));
    std::fwrite(crc.data(), 1, crc.size(), f);
}

/* Wraps raw bytes in a zlib stream that uses stored deflate blocks. */
inline std::vector<uint8_t> zlib_store(const std::vector<uint8_t>& raw) {
    std::vector<uint8_t> out;
    out.push_back(0x78); /* CMF: deflate, 32K window */
    out.push_back(0x01); /* FLG: no dict, fastest */

    size_t offset = 0;
    do {
        const size_t remaining = raw.size() - offset;
        const size_t n = remaining > 65535 ? 65535 : remaining;
        const bool final = (offset + n) >= raw.size();
        out.push_back(final ? 1 : 0); /* BFINAL + BTYPE=00 (stored) */
        out.push_back(static_cast<uint8_t>(n & 0xFF));
        out.push_back(static_cast<uint8_t>((n >> 8) & 0xFF));
        out.push_back(static_cast<uint8_t>(~n & 0xFF));
        out.push_back(static_cast<uint8_t>((~n >> 8) & 0xFF));
        if (n) out.insert(out.end(), raw.begin() + offset, raw.begin() + offset + n);
        offset += n;
    } while (offset < raw.size());

    const uint32_t adler = adler32(raw.data(), raw.size());
    out.push_back(static_cast<uint8_t>(adler >> 24));
    out.push_back(static_cast<uint8_t>(adler >> 16));
    out.push_back(static_cast<uint8_t>(adler >> 8));
    out.push_back(static_cast<uint8_t>(adler));
    return out;
}

/**
 * Writes an 8-bit truecolour PNG.
 *
 * @param rgb row-major RGB, 3 bytes per pixel, top row first.
 */
inline bool write_png_rgb(const char* path, int width, int height, const uint8_t* rgb) {
    if (!path || width <= 0 || height <= 0 || !rgb) return false;

    std::FILE* f = std::fopen(path, "wb");
    if (!f) return false;

    static const uint8_t kSignature[8] = {0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
    std::fwrite(kSignature, 1, sizeof(kSignature), f);

    std::vector<uint8_t> ihdr;
    put_u32(ihdr, static_cast<uint32_t>(width));
    put_u32(ihdr, static_cast<uint32_t>(height));
    ihdr.push_back(8); /* bit depth */
    ihdr.push_back(2); /* colour type: truecolour */
    ihdr.push_back(0); /* compression */
    ihdr.push_back(0); /* filter */
    ihdr.push_back(0); /* interlace */
    write_chunk(f, "IHDR", ihdr);

    std::vector<uint8_t> raw;
    raw.reserve(static_cast<size_t>(height) * (1 + static_cast<size_t>(width) * 3));
    for (int y = 0; y < height; ++y) {
        raw.push_back(0); /* filter type 0 (None) */
        raw.insert(raw.end(), rgb + static_cast<size_t>(y) * width * 3,
                   rgb + static_cast<size_t>(y + 1) * width * 3);
    }

    const std::vector<uint8_t> idat = zlib_store(raw);
    write_chunk(f, "IDAT", idat);
    write_chunk(f, "IEND", std::vector<uint8_t>());

    std::fclose(f);
    return true;
}

} /* namespace lvgl_render */

#endif /* LVGL_RENDER_PNG_WRITER_H */
