const Units = (() => {
  function altitude(meters, unit) {
    if (meters == null) return '—';
    if (unit === 'm') return Math.round(meters).toLocaleString() + ' m';
    return Math.round(meters * 3.28084).toLocaleString() + ' ft';
  }
  function speed(mps, unit) {
    if (mps == null) return '—';
    if (unit === 'kmh') return Math.round(mps * 3.6).toLocaleString() + ' km/h';
    if (unit === 'mph') return Math.round(mps * 2.23694).toLocaleString() + ' mph';
    return Math.round(mps * 1.94384).toLocaleString() + ' kt';
  }
  function vrate(mps, unit) {
    if (mps == null) return '—';
    const fpm = mps * 196.850;
    if (unit === 'm') return (mps >= 0 ? '+' : '') + mps.toFixed(1) + ' m/s';
    return (fpm >= 0 ? '+' : '') + Math.round(fpm).toLocaleString() + ' ft/min';
  }
  function distanceKm(km, unit) {
    if (km == null) return '—';
    if (unit === 'mph' || unit === 'kt') return (km * 0.539957).toFixed(0) + ' NM';
    return Math.round(km).toLocaleString() + ' km';
  }
  function distanceKmPrecise(km, unit) {
    if (km == null) return '—';
    if (unit === 'mph' || unit === 'kt') return (km * 0.539957).toFixed(1) + ' NM';
    return km.toFixed(1) + ' km';
  }
  function haversineKm(lat1, lon1, lat2, lon2) {
    const R = 6371;
    const dLat = (lat2 - lat1) * Math.PI / 180;
    const dLon = (lon2 - lon1) * Math.PI / 180;
    const a = Math.sin(dLat / 2) ** 2 + Math.cos(lat1 * Math.PI / 180) * Math.cos(lat2 * Math.PI / 180) * Math.sin(dLon / 2) ** 2;
    return R * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
  }
  function bearingDeg(lat1, lon1, lat2, lon2) {
    const phi1 = lat1 * Math.PI / 180, phi2 = lat2 * Math.PI / 180;
    const dLon = (lon2 - lon1) * Math.PI / 180;
    const y = Math.sin(dLon) * Math.cos(phi2);
    const x = Math.cos(phi1) * Math.sin(phi2) - Math.sin(phi1) * Math.cos(phi2) * Math.cos(dLon);
    return (Math.atan2(y, x) * 180 / Math.PI + 360) % 360;
  }
  function destPoint(lat, lon, bearing, distKm) {
    const R = 6371;
    const d = distKm / R;
    const brng = bearing * Math.PI / 180;
    const lat1 = lat * Math.PI / 180, lon1 = lon * Math.PI / 180;
    const lat2 = Math.asin(Math.sin(lat1) * Math.cos(d) + Math.cos(lat1) * Math.sin(d) * Math.cos(brng));
    const lon2 = lon1 + Math.atan2(Math.sin(brng) * Math.sin(d) * Math.cos(lat1), Math.cos(d) - Math.sin(lat1) * Math.sin(lat2));
    return [lat2 * 180 / Math.PI, (lon2 * 180 / Math.PI + 540) % 360 - 180];
  }
  function angleDiff(a, b) {
    let d = Math.abs(a - b) % 360;
    return d > 180 ? 360 - d : d;
  }
  function relTime(ts) {
    if (!ts) return '—';
    const s = Math.max(0, Math.round(Date.now() / 1000 - ts));
    if (s < 60) return s + '초 전';
    if (s < 3600) return Math.round(s / 60) + '분 전';
    return Math.round(s / 3600) + '시간 전';
  }
  function hhmm(ts, tz) {
    if (!ts) return '—';
    try {
      return new Date(ts * 1000).toLocaleTimeString('ko-KR', { hour: '2-digit', minute: '2-digit', timeZone: tz || undefined });
    } catch (e) {
      return new Date(ts * 1000).toLocaleTimeString('ko-KR', { hour: '2-digit', minute: '2-digit' });
    }
  }
  return { altitude, speed, vrate, distanceKm, distanceKmPrecise, haversineKm, bearingDeg, destPoint, angleDiff, relTime, hhmm };
})();
