const Predict = (() => {
  function flightPhase(a) {
    if (a.onGround) {
      return (a.velocity || 0) > 5 ? { code: 'ground_move', label: '지상 이동(이륙/착륙 활주 추정)' } : { code: 'parked', label: '지상(정지/저속)' };
    }
    const alt = a.baroAltitude ?? a.geoAltitude ?? 0;
    const vr = a.verticalRate || 0;
    if (vr > 1 && alt < 1000) return { code: 'initial_climb', label: '이륙 직후 상승' };
    if (vr > 1) return { code: 'climb', label: '상승 중' };
    if (vr < -1 && alt < 900) return { code: 'final_approach', label: '최종 접근/하강' };
    if (vr < -1) return { code: 'descent', label: '하강 중' };
    return { code: 'cruise', label: '순항' };
  }

  function originGuess(icao24, a) {
    const first = History.getFirstSeen(icao24);
    if (first && first.onGround && first.t) {
      const trail = History.getMemTrail(icao24);
      const firstPt = trail[0];
      if (firstPt) {
        const near = AirportsDb.isReady() ? AirportsDb.nearest(firstPt.lat, firstPt.lon, 15) : null;
        if (near) {
          return { confidence: 'observed', airport: near.airport, distanceKm: near.distanceKm,
            note: '이번 접속 중 지상에서 처음 관측되어 이 공항일 가능성이 높음' };
        }
      }
    }
    if (!a.onGround && a.trueTrack != null && AirportsDb.isReady()) {
      const backBearing = (a.trueTrack + 180) % 360;
      const cands = AirportsDb.candidatesAlongBearing(a.latitude, a.longitude, backBearing, { maxKm: 1600, minKm: 20, toleranceDeg: 30 });
      const withIata = cands.filter(c => c.airport.iata);
      const pick = withIata[0] || cands[0];
      if (pick) {
        return { confidence: 'predicted', airport: pick.airport, distanceKm: pick.distanceKm,
          note: '실시간 일정 정보 없이 현재 진행 방향의 반대쪽으로 추정 (낮은 신뢰도)' };
      }
    }
    return { confidence: 'unknown', airport: null, note: '출발지를 추정할 근거가 부족함' };
  }

  function destinationGuess(a) {
    if (a.onGround || a.trueTrack == null || !AirportsDb.isReady()) {
      return { confidence: 'unknown', airport: null, note: '목적지를 추정할 근거가 부족함' };
    }
    const alt = a.baroAltitude ?? a.geoAltitude ?? 0;
    const maxRangeKm = alt > 6000 ? 9000 : alt > 2000 ? 2500 : 600;
    const cands = AirportsDb.candidatesAlongBearing(a.latitude, a.longitude, a.trueTrack, { maxKm: maxRangeKm, minKm: 15, toleranceDeg: 22 });
    const withIata = cands.filter(c => c.airport.iata);
    const pick = withIata[0] || cands[0];
    if (!pick) return { confidence: 'unknown', airport: null, note: '진행 방향에서 적합한 공항을 찾지 못함' };
    return { confidence: 'predicted', airport: pick.airport, distanceKm: pick.distanceKm,
      note: '실시간 일정 정보 없이 현재 위치·방향·고도로 추정 (낮은~중간 신뢰도)' };
  }

  function etaMinutes(a, distanceKm) {
    const spd = a.velocity;
    if (!spd || spd < 10 || distanceKm == null) return null;
    return (distanceKm * 1000) / spd / 60;
  }

  function recentRealFlights(flightsArr, icao24) {
    if (!flightsArr || !flightsArr.length) return [];
    return flightsArr.slice().sort((x, y) => y.firstSeen - x.firstSeen).map(f => ({
      icao24, firstSeen: f.firstSeen, lastSeen: f.lastSeen,
      departureAirport: f.estDepartureAirport || null, arrivalAirport: f.estArrivalAirport || null,
      callsign: (f.callsign || '').trim() || null,
    }));
  }

  return { flightPhase, originGuess, destinationGuess, etaMinutes, recentRealFlights };
})();
