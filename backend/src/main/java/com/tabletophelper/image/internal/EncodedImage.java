package com.tabletophelper.image.internal;

/** An image's encoded bytes, as stored and served, with its type, size in pixels and SHA-256 in hex. */
record EncodedImage(byte[] bytes, String contentType, int width, int height, String sha256) {
}
