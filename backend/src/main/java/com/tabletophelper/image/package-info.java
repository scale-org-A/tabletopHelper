/**
 * Uploaded images: Battle Map backgrounds, characters' token images and the DM's monster images (D246). A background is
 * shrunk to at most 4,096 px on its longest side and re-encoded; a token image, a character's or a monster's, arrives
 * already cropped and shrunk by the browser and is kept as uploaded once its header checks out (TokenImageReader).
 * Either is stored once per content behind {@code ImageStorage} (Postgres for now) and served at a URL named by its
 * SHA-256, which never changes, so it can be cached for good. Each user's uploads may total 200 MB (ImageQuota), and
 * images nothing uses (a map, a saved map, a character or a monster) are deleted a day after their last upload
 * (UnusedImageCleanup). Other modules use only ImageService and its dto; the rest is internal (D151).
 */
package com.tabletophelper.image;
