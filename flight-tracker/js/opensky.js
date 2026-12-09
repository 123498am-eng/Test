const OpenSky = (() => {
  const BASE = 'https://opensky-network.org/api';
  const FIELDS = ['icao24', 'callsign', 'originCountry', 'timePosition', 'lastContact', 'longitude',
    'latitude', 'baroAltitude', 'onGround', 'velocity', 'trueTrack', 'verticalRate', 'sensors',
    'geoAltitude', 'squawk', 'spi', 'positionSource', 'category'];

  let bbox = null;
  let timer = null;
  let listeners = [];
  let statusListeners = [];
  let remaining = { states: null, flights: null, tracks: null };
  let retryAfter = { states: 0, flights: 0, tracks: 0 };
  let lastPollAt = 0;
  let consecutiveFailures = 0;
  let paused = false;

  function on(cb) { listeners.push(cb); }
  function onStatus(cb) { statusListeners.push(cb); }
  function emitStatus(s) { statusListeners.forEach(cb => { try { cb(s); } catch (e) {} }); }

  function parseStateVector(arr) {
    const o = {};
    FIELDS.forEach((f, i) => { o[f] = arr[i]; });
    o.icao24 = (o.icao24 || '').toUpperCase();
    o.callsign = (o.callsign || '').trim() || null;
    return o;
  }

  function bboxArea(b) {
    return Math.abs(b.lamax - b.lamin) * Math.abs(b.lomax - b.lomin);
  }

  function creditTier(area) {
    if (area <= 25) return 1;
    if (area <= 100) return 2;
    if (area <= 400) return 3;
    return 4;
  }

  function adaptiveIntervalMs(baseSeconds, bucketRemaining) {
    let mult = 1;
    if (bucketRemaining == null) mult = 1;
    else if (bucketRemaining < 10) mult = 8;
    else if (bucketRemaining < 50) mult = 4;
    else if (bucketRemaining < 150) mult = 2;
    return Math.max(baseSeconds, baseSeconds * mult) * 1000;
  }

  function setBBox(b) { bbox = b; }

  function readLimitHeaders(res, bucket) {
    const rem = res.headers.get('X-Rate-Limit-Remaining');
    const retry = res.headers.get('X-Rate-Limit-Retry-After-Seconds');
    if (rem != null) remaining[bucket] = parseInt(rem, 10);
    if (retry != null) retryAfter[bucket] = Date.now() + parseInt(retry, 10) * 1000;
  }

  async function pollOnce() {
    if (!bbox || paused) return;
    if (retryAfter.states > Date.now()) {
      emitStatus({ kind: 'rate_limited', bucket: 'states', retryAt: retryAfter.states });
      return;
    }
    const url = `${BASE}/states/all?lamin=${bbox.lamin}&lomin=${bbox.lomin}&lamax=${bbox.lamax}&lomax=${bbox.lomax}`;
    lastPollAt = Date.now();
    try {
      const res = await fetch(url, { cache: 'no-store' });
      readLimitHeaders(res, 'states');
      if (res.status === 429) {
        emitStatus({ kind: 'rate_limited', bucket: 'states', retryAt: retryAfter.states || Date.now() + 60000 });
        return;
      }
      if (!res.ok) {
        consecutiveFailures++;
        emitStatus({ kind: 'error', message: `HTTP ${res.status}`, consecutiveFailures });
        return;
      }
      consecutiveFailures = 0;
      const data = await res.json();
      const states = (data.states || []).map(parseStateVector);
      emitStatus({ kind: 'ok', time: data.time, count: states.length, remaining: remaining.states });
      listeners.forEach(cb => { try { cb(states, data.time); } catch (e) { console.error(e); } });
    } catch (e) {
      consecutiveFailures++;
      emitStatus({ kind: 'network_error', message: String(e && e.message || e), consecutiveFailures });
    }
  }

  function start(baseSeconds) {
    stop();
    const tick = async () => {
      await pollOnce();
      const interval = adaptiveIntervalMs(baseSeconds, remaining.states);
      timer = setTimeout(tick, interval);
    };
    tick();
  }

  function stop() {
    if (timer) clearTimeout(timer);
    timer = null;
  }

  function setPaused(p) { paused = p; if (!p) pollOnce(); }

  async function fetchFlightsForAircraft(icao24, beginUnix, endUnix) {
    if (retryAfter.flights > Date.now()) throw { rateLimited: true, retryAt: retryAfter.flights };
    const url = `${BASE}/flights/aircraft?icao24=${icao24.toLowerCase()}&begin=${beginUnix}&end=${endUnix}`;
    const res = await fetch(url, { cache: 'no-store' });
    readLimitHeaders(res, 'flights');
    if (res.status === 404) return [];
    if (res.status === 429) throw { rateLimited: true, retryAt: retryAfter.flights };
    if (!res.ok) throw new Error('flights HTTP ' + res.status);
    return res.json();
  }

  async function fetchFlightsForAirport(kind, airportIcao, beginUnix, endUnix) {
    const path = kind === 'arrival' ? 'flights/arrival' : 'flights/departure';
    const url = `${BASE}/${path}?airport=${airportIcao}&begin=${beginUnix}&end=${endUnix}`;
    const res = await fetch(url, { cache: 'no-store' });
    readLimitHeaders(res, 'flights');
    if (res.status === 404) return [];
    if (!res.ok) throw new Error(path + ' HTTP ' + res.status);
    return res.json();
  }

  async function fetchTrack(icao24, timeUnix = 0) {
    if (retryAfter.tracks > Date.now()) throw { rateLimited: true, retryAt: retryAfter.tracks };
    const url = `${BASE}/tracks/all?icao24=${icao24.toLowerCase()}&time=${timeUnix}`;
    const res = await fetch(url, { cache: 'no-store' });
    readLimitHeaders(res, 'tracks');
    if (res.status === 404) return null;
    if (res.status === 429) throw { rateLimited: true, retryAt: retryAfter.tracks };
    if (!res.ok) throw new Error('tracks HTTP ' + res.status);
    return res.json();
  }

  function getCreditStatus() { return { remaining: Object.assign({}, remaining), retryAfter: Object.assign({}, retryAfter) }; }
  function getBBoxCreditTier() { return bbox ? creditTier(bboxArea(bbox)) : null; }

  return {
    on, onStatus, setBBox, start, stop, setPaused, pollOnce,
    fetchFlightsForAircraft, fetchFlightsForAirport, fetchTrack,
    getCreditStatus, getBBoxCreditTier, bboxArea, creditTier,
  };
})();
