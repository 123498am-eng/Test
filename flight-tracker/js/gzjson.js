const GzJson = (() => {
  const cache = new Map();

  async function fetchJson(url) {
    if (cache.has(url)) return cache.get(url);
    const p = fetchJsonUncached(url);
    cache.set(url, p);
    try {
      return await p;
    } catch (e) {
      cache.delete(url);
      throw e;
    }
  }

  async function fetchJsonUncached(url) {
    const res = await fetch(url, { cache: 'force-cache' });
    if (!res.ok) {
      if (res.status === 404) return null;
      throw new Error(`fetch ${url} -> ${res.status}`);
    }
    const buf = new Uint8Array(await res.arrayBuffer());
    const isGz = url.endsWith('.gz') || (buf[0] === 0x1f && buf[1] === 0x8b);
    const text = isGz ? pako.inflate(buf, { toText: true }) : new TextDecoder('utf-8').decode(buf);
    return JSON.parse(text);
  }

  function clear(url) {
    if (url) cache.delete(url);
    else cache.clear();
  }

  return { fetchJson, clear };
})();
