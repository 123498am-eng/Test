const AirportsDb = (() => {
  let byIcao = null;
  let list = null;
  let readyPromise = null;

  function init() {
    if (readyPromise) return readyPromise;
    readyPromise = GzJson.fetchJson('data/airports.json.gz').then(d => {
      byIcao = d || {};
      list = Object.keys(byIcao).map(icao => toObj(icao));
      return true;
    });
    return readyPromise;
  }

  function toObj(icao) {
    const a = byIcao[icao];
    if (!a) return null;
    return { icao, name: a[0], city: a[1], country: a[2], lat: a[3], lon: a[4], elevation: a[5], iata: a[6], tz: a[7] };
  }

  function get(icao) {
    if (!byIcao || !icao) return null;
    return byIcao[icao] ? toObj(icao) : null;
  }

  function isReady() { return !!byIcao; }

  function search(query, limit = 12) {
    if (!list || !query) return [];
    const q = query.trim().toUpperCase();
    if (q.length < 2) return [];
    const out = [];
    for (const a of list) {
      if (!a) continue;
      if (a.icao === q || a.iata === q ||
          (a.name && a.name.toUpperCase().includes(q)) ||
          (a.city && a.city.toUpperCase().includes(q))) {
        out.push(a);
        if (out.length >= limit) break;
      }
    }
    return out;
  }

  function nearest(lat, lon, maxKm = 60, excludeIcao = null) {
    if (!list) return null;
    let best = null, bestD = Infinity;
    for (const a of list) {
      if (!a || a.lat == null || a.icao === excludeIcao) continue;
      const d = Units.haversineKm(lat, lon, a.lat, a.lon);
      if (d < bestD) { bestD = d; best = a; }
    }
    if (best && bestD <= maxKm) return { airport: best, distanceKm: bestD };
    return null;
  }

  function withinBBox(bbox, limit = 400) {
    if (!list) return [];
    const out = [];
    for (const a of list) {
      if (!a || a.lat == null) continue;
      if (a.lat < bbox.lamin || a.lat > bbox.lamax || a.lon < bbox.lomin || a.lon > bbox.lomax) continue;
      out.push(a);
      if (out.length >= limit) break;
    }
    return out;
  }

  function candidatesAlongBearing(lat, lon, bearing, opts = {}) {
    const maxKm = opts.maxKm || 4000;
    const minKm = opts.minKm || 20;
    const toleranceDeg = opts.toleranceDeg || 25;
    if (!list) return [];
    const out = [];
    for (const a of list) {
      if (!a || a.lat == null) continue;
      const d = Units.haversineKm(lat, lon, a.lat, a.lon);
      if (d < minKm || d > maxKm) continue;
      const brg = Units.bearingDeg(lat, lon, a.lat, a.lon);
      const diff = Units.angleDiff(brg, bearing);
      if (diff <= toleranceDeg) {
        out.push({ airport: a, distanceKm: d, bearingDiff: diff });
      }
    }
    out.sort((x, y) => (x.bearingDiff / toleranceDeg + x.distanceKm / maxKm) - (y.bearingDiff / toleranceDeg + y.distanceKm / maxKm));
    return out.slice(0, 5);
  }

  return { init, get, isReady, search, nearest, candidatesAlongBearing, withinBBox };
})();
