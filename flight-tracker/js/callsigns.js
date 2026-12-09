const Callsigns = (() => {
  const EMERGENCY_SQUAWK = { '7500': '하이재킹(공중납치) 코드', '7600': '통신 장애 코드', '7700': '비상 상황 코드' };

  function clean(callsign) {
    return (callsign || '').trim();
  }

  function operatorCode(callsign) {
    const cs = clean(callsign);
    const m = cs.match(/^([A-Z]{3})\d{1,4}[A-Z]?$/);
    return m ? m[1] : null;
  }

  function isLikelyAirlineFlight(callsign) {
    return !!operatorCode(callsign);
  }

  function squawkInfo(squawk) {
    if (!squawk) return null;
    return EMERGENCY_SQUAWK[squawk] || null;
  }

  return { clean, operatorCode, isLikelyAirlineFlight, squawkInfo, EMERGENCY_SQUAWK };
})();
