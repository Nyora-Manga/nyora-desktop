'use strict';

const PNG_SIGNATURE = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
// Chromium's nativeImage decodes PNG and JPEG only. WebP, AVIF, GIF and BMP
// pages always come back as an empty image, so they must not be routed
// through it: the offline store has already verified their structure,
// dimensions and byte limits before this validator runs.
const decodable = bytes => Buffer.isBuffer(bytes) && (bytes.subarray(0, 8).equals(PNG_SIGNATURE) || (bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff));

// Main-process page validation for offline downloads and imports: a real
// decode for the encodings nativeImage supports, gated on the bytes rather
// than any caller-supplied type.
function createImageValidator({ nativeImage }) {
  if (!nativeImage || typeof nativeImage.createFromBuffer !== 'function') throw new Error('Image validation requires nativeImage');
  return bytes => {
    if (!decodable(bytes)) return;
    const image = nativeImage.createFromBuffer(bytes);
    if (image.isEmpty()) throw new Error('This page could not be decoded as an image.');
    const size = image.getSize();
    if (size.width < 1 || size.height < 1 || size.width * size.height > 100000000) throw new Error('This image exceeds the supported size.');
  };
}

module.exports = { createImageValidator };
