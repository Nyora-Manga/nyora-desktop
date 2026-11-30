'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const { createImageValidator } = require('./image-validation.cjs');

// Electron's nativeImage decodes PNG and JPEG only; every other encoding the
// offline store accepts (WebP, AVIF, GIF, BMP) comes back as an empty image.
function fakeNativeImage({ empty = false, size = { width: 800, height: 1200 } } = {}) {
  const calls = [];
  return { calls, nativeImage: { createFromBuffer: bytes => { calls.push(bytes); return { isEmpty: () => empty, getSize: () => size }; } } };
}
const png = Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), Buffer.alloc(24)]);
const jpeg = Buffer.concat([Buffer.from([255, 216, 255, 224]), Buffer.alloc(28)]);
const webp = Buffer.concat([Buffer.from('RIFF'), Buffer.from([24, 0, 0, 0]), Buffer.from('WEBPVP8 '), Buffer.alloc(16)]);
const avif = Buffer.concat([Buffer.from([0, 0, 0, 28]), Buffer.from('ftypavif'), Buffer.alloc(20)]);
const gif = Buffer.concat([Buffer.from('GIF89a'), Buffer.alloc(26)]);
const bmp = Buffer.concat([Buffer.from('BM'), Buffer.alloc(30)]);

test('PNG and JPEG pages must decode through nativeImage and respect the pixel limit', () => {
  const ok = fakeNativeImage();
  const validate = createImageValidator(ok);
  validate(png, 'image/png'); validate(jpeg, 'image/jpeg');
  assert.equal(ok.calls.length, 2);
  assert.throws(() => createImageValidator(fakeNativeImage({ empty: true }))(png, 'image/png'), /could not be decoded/);
  assert.throws(() => createImageValidator(fakeNativeImage({ empty: true }))(jpeg, 'image/jpeg'), /could not be decoded/);
  assert.throws(() => createImageValidator(fakeNativeImage({ size: { width: 20000, height: 20000 } }))(png, 'image/png'), /exceeds the supported size/);
  assert.throws(() => createImageValidator(fakeNativeImage({ size: { width: 0, height: 10 } }))(jpeg, 'image/jpeg'), /exceeds the supported size/);
});

test('WebP, AVIF, GIF and BMP pages are accepted on the store’s structural validation, never sent to nativeImage', () => {
  const empty = fakeNativeImage({ empty: true });
  const validate = createImageValidator(empty);
  for (const [bytes, type] of [[webp, 'image/webp'], [avif, 'image/avif'], [gif, 'image/gif'], [bmp, 'image/bmp']]) {
    assert.doesNotThrow(() => validate(bytes, type), `${type} must not be rejected by the PNG/JPEG decoder`);
  }
  assert.equal(empty.calls.length, 0);
});

test('the decoder gate follows the bytes, not the caller-supplied type', () => {
  const empty = fakeNativeImage({ empty: true });
  const validate = createImageValidator(empty);
  assert.throws(() => validate(png, 'image/webp'), /could not be decoded/);
  assert.throws(() => validate(jpeg), /could not be decoded/);
  assert.doesNotThrow(() => validate(avif, 'image/png'));
  assert.equal(empty.calls.length, 2);
});

test('validator construction requires nativeImage', () => {
  assert.throws(() => createImageValidator({}), /nativeImage/);
});
