/* Manual, read-only scan of the currently rendered TikTok page. Returns a JSON
 * string to evaluateJavascript's callback; it never reads message text or uses
 * an Android JavaScript bridge. Candidate matching is deliberately narrow so
 * profile pictures and ordinary chat images are not imported as stickers. */
(function () {
  const selectors = [
    'img[alt="sticker" i]',
    'img[aria-label="sticker" i]',
    '[data-e2e="chat-message"] img[alt="sticker" i]',
    '[data-e2e="chat-msg-list"] img[alt="sticker" i]',
    '[class*="MessageContent"] img[class*="Sticker"]',
    '[class*="DivMessageContent"] img[class*="Sticker"]',
    '[class*="StickerImage"] img',
    'img[class*="StickerImage"]'
  ];
  // Exclude known non-message media. Avoid a generic "icon" match: TikTok's
  // sticker assets may include that word in a component/class name.
  const excluded = /avatar|profile|emoji(?:[-_ ]?picker)?|reaction/i;

  function candidateUrl(img) {
    if (!(img instanceof HTMLImageElement)) return null;
    const hint = `${img.alt || ''} ${img.getAttribute('aria-label') || ''} ` +
      `${img.getAttribute('class') || ''} ${img.parentElement?.getAttribute?.('class') || ''}`;
    const stickerMarked = (img.alt || '').toLowerCase() === 'sticker' ||
      (img.getAttribute('aria-label') || '').toLowerCase() === 'sticker' ||
      /sticker/i.test(hint);
    if (!stickerMarked || excluded.test(hint)) return null;
    const raw = img.currentSrc || img.src;
    if (!raw) return null;
    try {
      const url = new URL(raw, location.href);
      if (url.protocol !== 'https:') return null;
      return url.href;
    } catch (_) {
      return null;
    }
  }

  const urls = new Set();
  for (const selector of selectors) {
    document.querySelectorAll(selector).forEach((img) => {
      const url = candidateUrl(img);
      if (url) urls.add(url);
    });
  }
  // evaluateJavascript wraps its return value as a JS string. Native code
  // parses that string and validates every URL again before use.
  return JSON.stringify(Array.from(urls).slice(0, 300));
})()
