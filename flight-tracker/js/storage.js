const Storage = (() => {
  const NS = 'flighttracker.';
  const DEFAULT_SETTINGS = {
    unitAlt: 'ft', unitSpeed: 'kt', theme: 'dark', lang: 'ko',
    mapStyle: 'dark', showTrails: true, showAirports: true, showTerminator: false,
    clusterZoomThreshold: 7, pollSeconds: 12, altMin: -1000, altMax: 60000,
    onGroundFilter: 'all', militaryOnly: false, watchlistOnly: false,
    countryFilter: '', operatorFilter: '', typeFilter: '',
    proximityRadiusKm: 0, proximityLat: null, proximityLon: null,
    notifySound: true,
  };

  function safeGet(key, fallback) {
    try {
      const raw = localStorage.getItem(NS + key);
      return raw == null ? fallback : JSON.parse(raw);
    } catch (e) { return fallback; }
  }
  function safeSet(key, value) {
    try { localStorage.setItem(NS + key, JSON.stringify(value)); } catch (e) {}
  }

  function getSettings() {
    return Object.assign({}, DEFAULT_SETTINGS, safeGet('settings', {}));
  }
  function setSettings(partial) {
    const merged = Object.assign(getSettings(), partial);
    safeSet('settings', merged);
    return merged;
  }

  function getWatchlist() { return safeGet('watchlist', []); }
  function isWatched(icao24) { return getWatchlist().some(w => w.icao24 === icao24); }
  function toggleWatch(icao24, label) {
    const list = getWatchlist();
    const idx = list.findIndex(w => w.icao24 === icao24);
    if (idx >= 0) { list.splice(idx, 1); }
    else { list.push({ icao24, label: label || icao24, addedAt: Date.now() }); }
    safeSet('watchlist', list);
    return list;
  }

  function getAlertRules() { return safeGet('alertRules', []); }
  function setAlertRules(rules) { safeSet('alertRules', rules); }

  function getSeenToday() {
    const today = new Date().toISOString().slice(0, 10);
    const rec = safeGet('seenToday', { date: today, icao24s: [] });
    if (rec.date !== today) return { date: today, icao24s: [] };
    return rec;
  }
  function markSeenToday(icao24) {
    const rec = getSeenToday();
    if (!rec.icao24s.includes(icao24)) {
      rec.icao24s.push(icao24);
      safeSet('seenToday', rec);
      return true;
    }
    return false;
  }

  function getSeenTypesEver() { return safeGet('seenTypes', []); }
  function markSeenType(typecode) {
    const list = getSeenTypesEver();
    if (typecode && !list.includes(typecode)) {
      list.push(typecode);
      safeSet('seenTypes', list);
      return true;
    }
    return false;
  }

  function getHourlyStats() {
    const today = new Date().toISOString().slice(0, 10);
    const rec = safeGet('hourlyStats', { date: today, hours: new Array(24).fill(0) });
    if (rec.date !== today) return { date: today, hours: new Array(24).fill(0) };
    return rec;
  }
  function bumpHourly(count) {
    const rec = getHourlyStats();
    const h = new Date().getHours();
    if (count > rec.hours[h]) rec.hours[h] = count;
    safeSet('hourlyStats', rec);
    return rec;
  }

  return {
    getSettings, setSettings,
    getWatchlist, isWatched, toggleWatch,
    getAlertRules, setAlertRules,
    getSeenToday, markSeenToday,
    getSeenTypesEver, markSeenType,
    getHourlyStats, bumpHourly,
  };
})();
