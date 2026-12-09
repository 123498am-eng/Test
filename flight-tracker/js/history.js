const History = (() => {
  const MAX_MEM_POINTS = 600;
  const mem = new Map();
  let db = null;
  const heatBins = new Map();
  let maxConcurrent = 0;
  const seenEver = new Set();

  function openDb() {
    return new Promise((resolve) => {
      if (db) return resolve(db);
      if (!window.indexedDB) return resolve(null);
      const req = indexedDB.open('flighttracker-history', 1);
      req.onupgradeneeded = (ev) => {
        const d = ev.target.result;
        if (!d.objectStoreNames.contains('points')) {
          const store = d.createObjectStore('points', { keyPath: 'id', autoIncrement: true });
          store.createIndex('icao24_t', ['icao24', 't']);
          store.createIndex('t', 't');
        }
      };
      req.onsuccess = (ev) => { db = ev.target.result; resolve(db); };
      req.onerror = () => resolve(null);
    });
  }

  function record(icao24, point) {
    let buf = mem.get(icao24);
    if (!buf) {
      buf = { points: [], firstSeenAt: point.t, firstOnGround: point.onGround };
      mem.set(icao24, buf);
    }
    const last = buf.points[buf.points.length - 1];
    if (!last || last.t !== point.t) {
      buf.points.push(point);
      if (buf.points.length > MAX_MEM_POINTS) buf.points.shift();
    }
    seenEver.add(icao24);
    const binKey = Math.round(point.lat * 2) + ',' + Math.round(point.lon * 2);
    heatBins.set(binKey, (heatBins.get(binKey) || 0) + 1);
    openDb().then(d => {
      if (!d) return;
      try {
        const tx = d.transaction('points', 'readwrite');
        tx.objectStore('points').add({ icao24, t: point.t, lat: point.lat, lon: point.lon, alt: point.alt, spd: point.spd, vrate: point.vrate, trk: point.trk, onGround: point.onGround });
      } catch (e) {}
    });
  }

  function noteConcurrent(count) {
    if (count > maxConcurrent) maxConcurrent = count;
  }

  function getMemTrail(icao24) {
    const buf = mem.get(icao24);
    return buf ? buf.points.slice() : [];
  }

  function getFirstSeen(icao24) {
    const buf = mem.get(icao24);
    return buf ? { t: buf.firstSeenAt, onGround: buf.firstOnGround } : null;
  }

  async function getPersistedTrail(icao24, sinceTs = 0) {
    const d = await openDb();
    if (!d) return getMemTrail(icao24);
    return new Promise((resolve) => {
      const out = [];
      try {
        const tx = d.transaction('points', 'readonly');
        const idx = tx.objectStore('points').index('icao24_t');
        const range = IDBKeyRange.bound([icao24, sinceTs], [icao24, Infinity]);
        const req = idx.openCursor(range);
        req.onsuccess = (ev) => {
          const cur = ev.target.result;
          if (cur) { out.push(cur.value); cur.continue(); }
          else resolve(out);
        };
        req.onerror = () => resolve(out);
      } catch (e) { resolve(out); }
    });
  }

  async function pruneOlderThan(ts) {
    const d = await openDb();
    if (!d) return;
    try {
      const tx = d.transaction('points', 'readwrite');
      const idx = tx.objectStore('points').index('t');
      const req = idx.openCursor(IDBKeyRange.upperBound(ts));
      req.onsuccess = (ev) => {
        const cur = ev.target.result;
        if (cur) { cur.delete(); cur.continue(); }
      };
    } catch (e) {}
  }

  function toCSV(points) {
    const header = 'time_utc,lat,lon,alt_m,speed_mps,track_deg,vrate_mps,on_ground\n';
    const rows = points.map(p => [new Date(p.t * 1000).toISOString(), p.lat, p.lon, p.alt ?? '', p.spd ?? '', p.trk ?? '', p.vrate ?? '', !!p.onGround].join(','));
    return header + rows.join('\n');
  }

  function toGPX(points, name) {
    const pts = points.filter(p => p.lat != null && p.lon != null).map(p =>
      `<trkpt lat="${p.lat}" lon="${p.lon}">${p.alt != null ? `<ele>${p.alt.toFixed(1)}</ele>` : ''}<time>${new Date(p.t * 1000).toISOString()}</time></trkpt>`
    ).join('\n');
    return `<?xml version="1.0" encoding="UTF-8"?>\n<gpx version="1.1" creator="flight-tracker" xmlns="http://www.topografix.com/GPX/1/1">\n<trk><name>${escapeXml(name)}</name><trkseg>\n${pts}\n</trkseg></trk>\n</gpx>`;
  }

  function toKML(points, name) {
    const coords = points.filter(p => p.lat != null && p.lon != null).map(p => `${p.lon},${p.lat},${p.alt || 0}`).join(' ');
    return `<?xml version="1.0" encoding="UTF-8"?>\n<kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>${escapeXml(name)}</name>\n<Placemark><name>${escapeXml(name)}</name><LineString><altitudeMode>absolute</altitudeMode><coordinates>${coords}</coordinates></LineString></Placemark>\n</Document></kml>`;
  }

  function escapeXml(s) { return String(s || '').replace(/[<>&'"]/g, c => ({ '<': '&lt;', '>': '&gt;', '&': '&amp;', "'": '&apos;', '"': '&quot;' }[c])); }

  function downloadText(filename, text, mime) {
    const blob = new Blob([text], { type: mime });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url; a.download = filename;
    document.body.appendChild(a); a.click(); a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 2000);
  }

  function getHeatBins() { return heatBins; }
  function getStats() { return { maxConcurrent, uniqueSeen: seenEver.size }; }

  return {
    record, getMemTrail, getFirstSeen, getPersistedTrail, pruneOlderThan,
    toCSV, toGPX, toKML, downloadText, noteConcurrent, getHeatBins, getStats,
  };
})();
