const App = (() => {
  const aircraft = new Map();
  let selected = null;
  let settings = Storage.getSettings();
  const tickListeners = [];
  const selectListeners = [];
  let lastTickStates = [];
  let dailyMaxConcurrent = 0;
  let userLocation = null;

  function getUserLocation() { return userLocation; }
  function requestUserLocation() {
    return new Promise((resolve, reject) => {
      if (!navigator.geolocation) return reject(new Error('geolocation unsupported'));
      navigator.geolocation.getCurrentPosition(
        (pos) => { userLocation = { lat: pos.coords.latitude, lon: pos.coords.longitude }; resolve(userLocation); },
        (err) => reject(err), { timeout: 8000 }
      );
    });
  }
  function nearestToUser(limit = 5) {
    if (!userLocation) return [];
    return getAllRecords()
      .filter(r => r.state.latitude != null)
      .map(r => ({ rec: r, distanceKm: Units.haversineKm(userLocation.lat, userLocation.lon, r.state.latitude, r.state.longitude) }))
      .sort((x, y) => x.distanceKm - y.distanceKm)
      .slice(0, limit);
  }

  function onTick(cb) { tickListeners.push(cb); }
  function onSelectionChange(cb) { selectListeners.push(cb); }

  function getSettings() { return settings; }
  function setSettings(partial) {
    settings = Storage.setSettings(partial);
    applyFilters();
    return settings;
  }

  function getRecord(icao24) { return aircraft.get(icao24) || null; }
  function getAllRecords() { return Array.from(aircraft.values()); }
  function getSelected() { return selected; }

  function resolveDb(icao24) {
    const rec = aircraft.get(icao24);
    if (!rec || rec.resolving || rec.db) return;
    rec.resolving = true;
    AircraftDb.lookup(icao24).then(db => {
      rec.db = db;
      rec.resolving = false;
      if (db && db.typeCode) {
        if (Storage.markSeenType(db.typeCode)) {
          UI.toast(`오늘 처음 보는 기종: ${AircraftDb.typeLongName(db.typeCode)}`);
        }
      }
      const opCode = Callsigns.operatorCode(rec.state.callsign);
      if (opCode) rec.opInfo = AircraftDb.operatorInfo(opCode);
      refreshMarker(icao24);
      if (selected === icao24) selectListeners.forEach(cb => cb(icao24));
    }).catch(() => { rec.resolving = false; });
  }

  function refreshMarker(icao24) {
    const rec = aircraft.get(icao24);
    if (!rec) return;
    rec.state._military = rec.db && rec.db.flags && rec.db.flags.military;
    MapView.upsertAircraft(rec.state, { military: rec.state._military });
  }

  function passesFilters(rec) {
    const a = rec.state;
    const s = settings;
    const alt = (a.baroAltitude ?? a.geoAltitude ?? 0);
    const altFt = alt * 3.28084;
    if (altFt < s.altMin || altFt > s.altMax) return false;
    if (s.onGroundFilter === 'airborne' && a.onGround) return false;
    if (s.onGroundFilter === 'ground' && !a.onGround) return false;
    if (s.militaryOnly && !(rec.db && rec.db.flags && rec.db.flags.military)) return false;
    if (s.watchlistOnly && !Storage.isWatched(a.icao24)) return false;
    if (s.countryFilter && !(a.originCountry || '').toLowerCase().includes(s.countryFilter.toLowerCase())) return false;
    if (s.operatorFilter) {
      const opName = (rec.opInfo && rec.opInfo.name) || '';
      const opCode = Callsigns.operatorCode(a.callsign) || '';
      const q = s.operatorFilter.toLowerCase();
      if (!opName.toLowerCase().includes(q) && !opCode.toLowerCase().includes(q)) return false;
    }
    if (s.typeFilter) {
      const t = (rec.db && (rec.db.typeCode + ' ' + (rec.db.typeLong || ''))) || '';
      if (!t.toLowerCase().includes(s.typeFilter.toLowerCase())) return false;
    }
    const gf = MapView.getGeofenceBounds && MapView.getGeofenceBounds();
    if (gf && a.latitude != null && !gf.contains([a.latitude, a.longitude])) return false;
    return true;
  }

  function applyFilters() {
    MapView.setVisibleFilter((a) => {
      const rec = aircraft.get(a.icao24);
      return rec ? passesFilters(rec) : true;
    });
    for (const icao24 of aircraft.keys()) refreshMarker(icao24);
  }

  function handleStates(states, time) {
    const present = new Set();
    for (const a of states) {
      present.add(a.icao24);
      let rec = aircraft.get(a.icao24);
      if (!rec) {
        rec = { state: a, db: null, opInfo: null, resolving: false };
        aircraft.set(a.icao24, rec);
      } else {
        rec.state = a;
      }
      if (a.latitude != null && a.longitude != null) {
        History.record(a.icao24, {
          t: a.timePosition || time, lat: a.latitude, lon: a.longitude,
          alt: a.baroAltitude ?? a.geoAltitude, spd: a.velocity, trk: a.trueTrack,
          vrate: a.verticalRate, onGround: a.onGround,
        });
      }
      Storage.markSeenToday(a.icao24);
      if (!rec.db) resolveDb(a.icao24);
      MapView.upsertAircraft(a, { military: rec.db && rec.db.flags && rec.db.flags.military });
    }
    for (const icao24 of Array.from(aircraft.keys())) {
      if (!present.has(icao24)) {
        aircraft.delete(icao24);
        MapView.removeAircraft(icao24);
      }
    }
    History.noteConcurrent(states.length);
    if (states.length > dailyMaxConcurrent) dailyMaxConcurrent = states.length;
    lastTickStates = states;
    Alerts.evaluate(states);
    if (selected && !aircraft.has(selected)) selectAircraft(null);
    tickListeners.forEach(cb => cb(states));
  }

  function selectAircraft(icao24) {
    selected = icao24;
    MapView.setSelected(icao24, (id) => { const r = aircraft.get(id); return r ? r.state : null; });
    if (icao24) {
      const rec = aircraft.get(icao24);
      if (rec && !rec.db) resolveDb(icao24);
    }
    selectListeners.forEach(cb => cb(icao24));
  }

  async function init() {
    document.documentElement.setAttribute('data-theme', settings.theme);
    await Promise.all([AircraftDb.init(), AirportsDb.init()]);
    MapView.init('map', settings.mapStyle);
    MapView.setLayerVisible('airports', settings.showAirports);
    MapView.setLayerVisible('terminator', settings.showTerminator);
    if (settings.showTerminator) MapView.renderTerminator();
    MapView.onSelect(selectAircraft);
    MapView.onMove((bbox, zoom) => {
      OpenSky.setBBox(bbox);
      refreshAirportLayer(bbox, zoom);
    });
    applyFilters();
    OpenSky.setBBox(MapView.getBBox());
    UI.init();
    OpenSky.on(handleStates);
    OpenSky.onStatus(UI.updateStatus);
    OpenSky.start(settings.pollSeconds);
    refreshAirportLayer(MapView.getBBox(), MapView.currentZoom());
    setInterval(() => { if (settings.showTerminator) MapView.renderTerminator(); }, 5 * 60 * 1000);
    applyPermalink();
  }

  function refreshAirportLayer(bbox, zoom) {
    if (!settings.showAirports || !AirportsDb.isReady() || zoom < 5) { MapView.showAirports([], zoom); return; }
    MapView.showAirports(AirportsDb.withinBBox(bbox, 500), zoom);
  }

  function applyPermalink() {
    const hash = location.hash.replace('#', '');
    if (!hash) return;
    const params = new URLSearchParams(hash);
    const icao = params.get('ac');
    const lat = parseFloat(params.get('lat')), lon = parseFloat(params.get('lon')), z = parseFloat(params.get('z'));
    if (!isNaN(lat) && !isNaN(lon)) MapView.panTo(lat, lon, isNaN(z) ? undefined : z);
    if (icao) setTimeout(() => selectAircraft(icao.toUpperCase()), 1500);
  }

  function buildPermalink(icao24) {
    const c = MapView.getMap().getCenter();
    const params = new URLSearchParams();
    if (icao24) params.set('ac', icao24);
    params.set('lat', c.lat.toFixed(4));
    params.set('lon', c.lng.toFixed(4));
    params.set('z', MapView.currentZoom());
    return location.origin + location.pathname + '#' + params.toString();
  }

  function getLastStates() { return lastTickStates; }
  function getDailyMaxConcurrent() { return dailyMaxConcurrent; }

  return {
    init, onTick, onSelectionChange, getSettings, setSettings,
    getRecord, getAllRecords, getSelected, selectAircraft, applyFilters,
    buildPermalink, getLastStates, getDailyMaxConcurrent,
    getUserLocation, requestUserLocation, nearestToUser,
  };
})();

document.addEventListener('DOMContentLoaded', () => {
  App.init().catch(err => {
    console.error(err);
    const el = document.getElementById('dataStatus');
    if (el) el.textContent = '초기화 오류: ' + err.message;
  });
});
