const Alerts = (() => {
  let listeners = [];
  let prevPresent = new Set();
  let prevOnGround = new Map();
  const activeEmergencies = new Map();

  function on(cb) { listeners.push(cb); }
  function emit(evt) { listeners.forEach(cb => { try { cb(evt); } catch (e) {} }); }

  function evaluate(states) {
    const settings = Storage.getSettings();
    const watch = new Set(Storage.getWatchlist().map(w => w.icao24));
    const callsignRules = new Set(Storage.getAlertRules().map(r => r.callsign));
    const nowPresent = new Set();

    for (const a of states) {
      nowPresent.add(a.icao24);
      const sq = Callsigns.squawkInfo(a.squawk);
      if (sq && !activeEmergencies.has(a.icao24)) {
        activeEmergencies.set(a.icao24, a.squawk);
        emit({ type: 'emergency', icao24: a.icao24, callsign: a.callsign, squawk: a.squawk, message: sq });
      } else if (!sq && activeEmergencies.has(a.icao24)) {
        activeEmergencies.delete(a.icao24);
      }

      if (watch.has(a.icao24)) {
        if (!prevPresent.has(a.icao24)) {
          emit({ type: 'watchlist_appeared', icao24: a.icao24, callsign: a.callsign });
        }
        const wasGround = prevOnGround.get(a.icao24);
        if (wasGround === false && a.onGround === true) {
          emit({ type: 'watchlist_landed', icao24: a.icao24, callsign: a.callsign });
        }
        if (wasGround === true && a.onGround === false) {
          emit({ type: 'watchlist_departed', icao24: a.icao24, callsign: a.callsign });
        }
      }
      prevOnGround.set(a.icao24, a.onGround);

      if (a.callsign && callsignRules.has(a.callsign) && !prevPresent.has(a.icao24)) {
        emit({ type: 'callsign_rule', icao24: a.icao24, callsign: a.callsign });
      }

      if (settings.proximityRadiusKm > 0 && settings.proximityLat != null && a.latitude != null) {
        const d = Units.haversineKm(settings.proximityLat, settings.proximityLon, a.latitude, a.longitude);
        if (d <= settings.proximityRadiusKm && !prevPresent.has(a.icao24 + '_prox')) {
          emit({ type: 'proximity', icao24: a.icao24, callsign: a.callsign, distanceKm: d });
          nowPresent.add(a.icao24 + '_prox');
        } else if (d <= settings.proximityRadiusKm) {
          nowPresent.add(a.icao24 + '_prox');
        }
      }
    }
    prevPresent = nowPresent;
  }

  return { on, evaluate };
})();
