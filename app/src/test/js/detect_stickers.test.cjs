const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const test = require('node:test');
const vm = require('node:vm');

const assetPath = path.resolve(__dirname, '../../main/assets/detect_stickers.js');
const fixturePath = path.resolve(__dirname, 'fixtures/detector-cases.json');
const detectorSource = fs.readFileSync(assetPath, 'utf8');
const fixtures = JSON.parse(fs.readFileSync(fixturePath, 'utf8'));

function runDetector(fixture) {
  class FakeImage {
    constructor(data) {
      this.alt = data.alt;
      this.className = data.className;
      this.currentSrc = data.currentSrc;
      this.src = data.src;
      this.parentElement = {
        getAttribute(name) {
          return name === 'class' ? data.parentClassName : null;
        }
      };
      this.getAttribute = (name) => {
        if (name === 'aria-label') return data.ariaLabel || null;
        if (name === 'class') return data.className || null;
        return null;
      };
    }
  }

  const images = new Map(fixture.images.map((image) => [image.id, new FakeImage(image)]));
  const document = {
    querySelectorAll(selector) {
      return (fixture.selectorMatches[selector] || []).map((id) => images.get(id));
    }
  };
  const context = {
    document,
    HTMLImageElement: FakeImage,
    URL,
    location: { href: 'https://www.tiktok.com/messages' }
  };
  return JSON.parse(vm.runInNewContext(detectorSource, context));
}

test('captures marked message stickers, uses currentSrc and deduplicates selector overlap', () => {
  assert.deepEqual(runDetector(fixtures.messageChat), fixtures.messageChat.expected);
});

test('does not capture avatars, ordinary images or insecure image URLs', () => {
  const result = runDetector(fixtures.messageChat);
  assert.equal(result.includes('https://p16.tiktokcdn.com/avatar.webp'), false);
  assert.equal(result.includes('https://p16.tiktokcdn.com/photo.webp'), false);
  assert.equal(result.some((url) => url.startsWith('http://')), false);
});

test('returns no candidates for an unrecognized DOM instead of scanning every image', () => {
  assert.deepEqual(runDetector(fixtures.unknownDom), []);
});

test('preserves signed query parameters while normalizing candidate URLs', () => {
  const [url] = runDetector(fixtures.messageChat);
  assert.equal(new URL(url).searchParams.get('x'), '1');
});
