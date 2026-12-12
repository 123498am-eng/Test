const UI = (() => {
  const $ = (id) => document.getElementById(id);
  let activeTab = 'filters';
  let playbackTimer = null;

  function openPanel(id) { $(id).hidden = false; }
  function closePanel(id) { $(id).hidden = true; }
  function togglePanel(id) { $(id).hidden = !$(id).hidden; }

  function positionSearchResults() {
    const r = $('searchInput').getBoundingClientRect();
    const host = $('searchResults');
    host.style.left = r.left + 'px';
    host.style.top = (r.bottom + 6) + 'px';
    host.style.width = r.width + 'px';
  }

  function toast(msg, ms = 3500) {
    const host = $('toastHost');
    const el = document.createElement('div');
    el.className = 'toast';
    el.textContent = msg;
    host.appendChild(el);
    setTimeout(() => el.remove(), ms);
  }

  function beep() {
    try {
      const ctx = new (window.AudioContext || window.webkitAudioContext)();
      const o = ctx.createOscillator(), g = ctx.createGain();
      o.frequency.value = 880; o.connect(g); g.connect(ctx.destination);
      g.gain.setValueAtTime(0.08, ctx.currentTime);
      o.start(); o.stop(ctx.currentTime + 0.18);
      setTimeout(() => ctx.close(), 400);
    } catch (e) {}
  }

  function syncAlertBannerHeight() {
    document.documentElement.style.setProperty('--alert-h', $('alertBanner').offsetHeight + 'px');
  }

  function pushAlertBanner(html, cls, autoMs) {
    const host = $('alertBanner');
    host.hidden = false;
    const el = document.createElement('div');
    el.className = 'alertItem' + (cls ? ' ' + cls : '');
    el.innerHTML = html + '<button data-dismiss>닫기</button>';
    const dismiss = () => { el.remove(); if (!host.children.length) host.hidden = true; syncAlertBannerHeight(); };
    el.querySelector('[data-dismiss]').onclick = dismiss;
    host.appendChild(el);
    syncAlertBannerHeight();
    if (autoMs) setTimeout(dismiss, autoMs);
  }

  function updateStatus(s) {
    const el = $('dataStatus'), credit = $('creditStatus');
    if (s.kind === 'ok') {
      el.textContent = `연결됨 · ${Units.hhmm(s.time)} 갱신 · ${s.count}대`;
      el.style.color = '';
      if (s.remaining != null) credit.textContent = `남은 크레딧 ${s.remaining}/400`;
    } else if (s.kind === 'rate_limited') {
      const secs = Math.max(0, Math.round((s.retryAt - Date.now()) / 1000));
      el.textContent = `요청 한도 도달 · ${secs}초 후 재시도`;
      el.style.color = 'var(--warn)';
    } else if (s.kind === 'network_error') {
      const extra = s.consecutiveFailures > 1 ? ` · 연속 ${s.consecutiveFailures}회, 점점 느리게 재시도` : ' · 재시도 중';
      el.textContent = 'OpenSky 서버 연결 실패' + extra;
      el.style.color = 'var(--danger)';
    } else {
      const extra = s.consecutiveFailures > 1 ? ` (연속 ${s.consecutiveFailures}회)` : '';
      el.textContent = `OpenSky 오류: ${s.message}${extra}`;
      el.style.color = 'var(--danger)';
    }
  }

  function renderFiltersTab() {
    const s = App.getSettings();
    $('sideBody').innerHTML = `
      <h4 class="sec">고도 범위 (ft)</h4>
      <div class="row"><input type="number" id="fAltMin" value="${s.altMin}" style="width:90px"> ~
        <input type="number" id="fAltMax" value="${s.altMax}" style="width:90px"></div>
      <h4 class="sec">상태</h4>
      <div class="chipRow" id="fGround">
        ${['all', 'airborne', 'ground'].map(v => `<span class="chip ${s.onGroundFilter === v ? 'active' : ''}" data-v="${v}">${v === 'all' ? '전체' : v === 'airborne' ? '비행 중' : '지상'}</span>`).join('')}
      </div>
      <div class="row"><label>군용기만</label><input type="checkbox" id="fMil" ${s.militaryOnly ? 'checked' : ''}></div>
      <div class="row"><label>관심목록만</label><input type="checkbox" id="fWatch" ${s.watchlistOnly ? 'checked' : ''}></div>
      <h4 class="sec">국가 / 운항사 / 기종</h4>
      <div class="row"><input type="text" id="fCountry" placeholder="등록 국가 (예: Korea)" value="${s.countryFilter || ''}"></div>
      <div class="row"><input type="text" id="fOperator" placeholder="운항사명 또는 코드 (예: KAL)" value="${s.operatorFilter || ''}"></div>
      <div class="row"><input type="text" id="fType" placeholder="기종 (예: A320)" value="${s.typeFilter || ''}"></div>
      <h4 class="sec">근접 알림</h4>
      <div class="row"><label>반경(km, 0=끄기)</label><input type="number" id="fProxKm" value="${s.proximityRadiusKm || 0}" style="width:70px"></div>
      <button class="btn" id="fProxHere">지도 중심을 기준점으로</button>
      <button class="btn" id="fProxMe">내 위치를 기준점으로</button>
      <hr class="sep">
      <h4 class="sec">지역 감시</h4>
      <button class="btn" id="fGeofenceDraw">사각형으로 지역 지정</button>
      <button class="btn" id="fGeofenceClear">지역 지정 해제</button>
      <hr class="sep">
      <button class="btn" id="fReset">필터 초기화</button>
    `;
    $('fAltMin').onchange = (e) => App.setSettings({ altMin: parseFloat(e.target.value) || -1000 });
    $('fAltMax').onchange = (e) => App.setSettings({ altMax: parseFloat(e.target.value) || 60000 });
    $('fGround').querySelectorAll('.chip').forEach(chip => {
      chip.onclick = () => { App.setSettings({ onGroundFilter: chip.dataset.v }); renderFiltersTab(); };
    });
    $('fMil').onchange = (e) => App.setSettings({ militaryOnly: e.target.checked });
    $('fWatch').onchange = (e) => App.setSettings({ watchlistOnly: e.target.checked });
    $('fCountry').oninput = debounce((e) => App.setSettings({ countryFilter: e.target.value }), 300);
    $('fOperator').oninput = debounce((e) => App.setSettings({ operatorFilter: e.target.value }), 300);
    $('fType').oninput = debounce((e) => App.setSettings({ typeFilter: e.target.value }), 300);
    $('fProxKm').onchange = (e) => App.setSettings({ proximityRadiusKm: parseFloat(e.target.value) || 0 });
    $('fProxHere').onclick = () => {
      const c = MapView.getMap().getCenter();
      App.setSettings({ proximityLat: c.lat, proximityLon: c.lng });
      toast('근접 알림 기준점을 지도 중심으로 설정함');
    };
    $('fProxMe').onclick = () => {
      App.requestUserLocation().then(loc => {
        App.setSettings({ proximityLat: loc.lat, proximityLon: loc.lon });
        toast('내 위치를 기준점으로 설정함');
      }).catch(() => toast('위치 정보를 가져올 수 없습니다 (권한 필요)'));
    };
    $('fGeofenceDraw').onclick = () => {
      toast('지도에서 두 지점을 클릭해 사각형을 그려주세요');
      MapView.setGeofenceMode(true, () => { App.applyFilters(); toast('지역 지정 완료'); });
    };
    $('fGeofenceClear').onclick = () => { MapView.clearGeofence(); App.applyFilters(); };
    $('fReset').onclick = () => {
      App.setSettings({ altMin: -1000, altMax: 60000, onGroundFilter: 'all', militaryOnly: false, watchlistOnly: false, countryFilter: '', operatorFilter: '', typeFilter: '', proximityRadiusKm: 0 });
      MapView.clearGeofence(); App.applyFilters();
      renderFiltersTab();
    };
  }

  function renderLayersTab() {
    const s = App.getSettings();
    $('sideBody').innerHTML = `
      <h4 class="sec">지도 스타일</h4>
      <div class="chipRow" id="lStyle">
        ${['dark', 'light', 'osm', 'satellite'].map(v => `<span class="chip ${s.mapStyle === v ? 'active' : ''}" data-v="${v}">${{ dark: '다크', light: '라이트', osm: 'OSM', satellite: '위성' }[v]}</span>`).join('')}
      </div>
      <h4 class="sec">레이어</h4>
      <div class="row"><label>공항 표시</label><input type="checkbox" id="lAirports" ${s.showAirports ? 'checked' : ''}></div>
      <div class="row"><label>이동 궤적(선택 항공기)</label><input type="checkbox" id="lTrails" ${s.showTrails ? 'checked' : ''}></div>
      <div class="row"><label>밤/낮 경계선</label><input type="checkbox" id="lTerminator" ${s.showTerminator ? 'checked' : ''}></div>
      <button class="btn" id="lHeat">이번 세션 혼잡도 히트맵 보기</button>
      <hr class="sep">
      <h4 class="sec">갱신 주기</h4>
      <div class="row"><label>기본 주기(초)</label><input type="number" id="lPoll" value="${s.pollSeconds}" min="5" max="60" style="width:70px"></div>
      <p class="muted">무료 API는 하루 요청 한도가 있어, 남은 한도가 적어지면 자동으로 주기가 늘어납니다.</p>
    `;
    $('lStyle').querySelectorAll('.chip').forEach(chip => {
      chip.onclick = () => { App.setSettings({ mapStyle: chip.dataset.v }); MapView.setTileStyle(chip.dataset.v); renderLayersTab(); };
    });
    $('lAirports').onchange = (e) => { App.setSettings({ showAirports: e.target.checked }); MapView.setLayerVisible('airports', e.target.checked); };
    $('lTrails').onchange = (e) => App.setSettings({ showTrails: e.target.checked });
    $('lTerminator').onchange = (e) => {
      App.setSettings({ showTerminator: e.target.checked });
      MapView.setLayerVisible('terminator', e.target.checked);
      if (e.target.checked) MapView.renderTerminator();
    };
    $('lHeat').onclick = () => { MapView.renderHeat(History.getHeatBins()); MapView.setLayerVisible('heat', true); toast('히트맵은 이번 접속 동안 모인 위치만 반영함'); };
    $('lPoll').onchange = (e) => { App.setSettings({ pollSeconds: parseInt(e.target.value, 10) || 12 }); OpenSky.start(App.getSettings().pollSeconds); };
  }

  function renderWatchlistTab() {
    const list = Storage.getWatchlist();
    $('sideBody').innerHTML = list.length ? `<div class="aircraftList">${list.map(w => `
      <div class="aircraftRow" data-icao="${w.icao24}">
        <span class="cs">${w.label}</span><span class="sub">${w.icao24}</span>
      </div>`).join('')}</div>` : '<p class="muted">관심목록이 비어 있습니다. 상세 패널에서 ★ 버튼으로 추가하세요.</p>';
    $('sideBody').querySelectorAll('.aircraftRow').forEach(row => {
      row.onclick = () => { App.selectAircraft(row.dataset.icao); openPanel('detailPanel'); };
    });
  }

  function renderStatsTab() {
    const seenToday = Storage.getSeenToday();
    const types = Storage.getSeenTypesEver();
    const hourly = Storage.getHourlyStats();
    const maxH = Math.max(1, ...hourly.hours);
    $('sideBody').innerHTML = `
      <h4 class="sec">오늘</h4>
      <div class="kv"><b>고유 항공기</b><span>${seenToday.icao24s.length}대</span></div>
      <div class="kv"><b>동시 최대</b><span>${App.getDailyMaxConcurrent()}대</span></div>
      <div class="kv"><b>누적 기종 수</b><span>${types.length}종</span></div>
      <h4 class="sec">시간대별 혼잡도(오늘, 화면 기준 최대)</h4>
      <div style="display:flex;gap:2px;align-items:flex-end;height:60px">
        ${hourly.hours.map((v, h) => `<div title="${h}시: ${v}대" style="flex:1;background:var(--accent);opacity:${0.25 + 0.75 * v / maxH};height:${5 + 55 * v / maxH}px"></div>`).join('')}
      </div>
      <p class="muted">00시 ~ 23시 (이 기기 시간 기준)</p>
      <hr class="sep">
      <h4 class="sec">내 위치 기준 가까운 항공기</h4>
      ${App.getUserLocation() ? renderNearestList() : '<button class="btn" id="sUseLoc">내 위치 사용</button>'}
    `;
    const btn = $('sUseLoc');
    if (btn) btn.onclick = () => App.requestUserLocation().then(() => renderStatsTab()).catch(() => toast('위치 권한이 필요합니다'));
    $('sideBody').querySelectorAll('.aircraftRow[data-icao]').forEach(row => {
      row.onclick = () => { App.selectAircraft(row.dataset.icao); openPanel('detailPanel'); };
    });
  }

  function renderNearestList() {
    const s = Storage.getSettings();
    const items = App.nearestToUser(5);
    if (!items.length) return '<p class="muted">주변에 감지된 항공기가 없습니다.</p>';
    return `<div class="aircraftList">${items.map(({ rec, distanceKm }) => `
      <div class="aircraftRow" data-icao="${rec.state.icao24}">
        <span class="cs">${rec.state.callsign || rec.state.icao24}</span>
        <span class="sub">${Units.distanceKm(distanceKm, s.unitSpeed)}</span>
      </div>`).join('')}</div>`;
  }

  function renderAlertsTab() {
    const rules = Storage.getAlertRules();
    $('sideBody').innerHTML = `
      <h4 class="sec">자동 알림</h4>
      <p class="muted">비상 스쿽(7500/7600/7700), 관심목록 등장/착륙/출발, 근접 반경은 항상 감시합니다.</p>
      <div class="row"><label>알림음</label><input type="checkbox" id="aSound" ${Storage.getSettings().notifySound ? 'checked' : ''}></div>
      <hr class="sep">
      <h4 class="sec">특정 콜사인 등장 알림</h4>
      <div class="row"><input type="text" id="aCallsign" placeholder="예: KAL123"></div>
      <button class="btn" id="aAddRule">추가</button>
      <div id="aRuleList" class="aircraftList" style="margin-top:8px">
        ${rules.map((r, i) => `<div class="aircraftRow"><span class="cs">${r.callsign}</span><button class="btn danger" data-i="${i}" style="margin-left:auto">삭제</button></div>`).join('')}
      </div>
    `;
    $('aSound').onchange = (e) => App.setSettings({ notifySound: e.target.checked });
    $('aAddRule').onclick = () => {
      const v = $('aCallsign').value.trim().toUpperCase();
      if (!v) return;
      const rules2 = Storage.getAlertRules();
      rules2.push({ callsign: v });
      Storage.setAlertRules(rules2);
      renderAlertsTab();
    };
    $('sideBody').querySelectorAll('[data-i]').forEach(btn => {
      btn.onclick = () => {
        const rules2 = Storage.getAlertRules();
        rules2.splice(parseInt(btn.dataset.i, 10), 1);
        Storage.setAlertRules(rules2);
        renderAlertsTab();
      };
    });
  }

  const TAB_RENDERERS = { filters: renderFiltersTab, layers: renderLayersTab, watchlist: renderWatchlistTab, stats: renderStatsTab, alerts: renderAlertsTab };

  function switchTab(tab) {
    activeTab = tab;
    document.querySelectorAll('#sideTabs .tabBtn').forEach(b => b.classList.toggle('active', b.dataset.tab === tab));
    TAB_RENDERERS[tab]();
  }

  function flagRow(db) {
    if (!db || !db.flags) return '';
    const tags = [];
    if (db.flags.military) tags.push('<span class="flagTag mil">군용 추정</span>');
    if (db.flags.pia) tags.push('<span class="flagTag pia">신원 비공개(PIA)</span>');
    if (db.flags.ladd) tags.push('<span class="flagTag ladd">소유자 정보 비공개 요청(LADD)</span>');
    return tags.length ? `<div style="margin:6px 0">${tags.join('')}</div>` : '';
  }

  function confidenceLabel(c) {
    return { observed: '세션 중 직접 관측', recorded: '실제 기록', predicted: '추정(실시간 일정 없음)', unknown: '불명' }[c] || c;
  }

  async function renderDetail(icao24) {
    const rec = App.getRecord(icao24);
    if (!rec) { $('detailBody').innerHTML = '<p class="muted">선택한 항공기를 더 이상 찾을 수 없습니다.</p>'; return; }
    const a = rec.state, db = rec.db, op = rec.opInfo;
    const settings = Storage.getSettings();
    const countryFlag = Countries.flagEmoji(a.originCountry);
    const regFlag = db && db.registration ? Countries.flagEmoji(op ? op.country : a.originCountry) : '';
    $('detailTitle').innerHTML = `${a.callsign || icao24} ${Storage.isWatched(icao24) ? '★' : ''}`;

    const phase = Predict.flightPhase(a);
    const origin = Predict.originGuess(icao24, a);
    const dest = Predict.destinationGuess(a);

    MapView.clearRoute();
    if (settings.showTrails) MapView.drawTrail(History.getMemTrail(icao24));
    const originLL = origin.airport ? [origin.airport.lat, origin.airport.lon] : null;
    const destLL = dest.airport ? [dest.airport.lat, dest.airport.lon] : null;
    if (originLL && a.latitude != null) MapView.drawRoute(originLL, [a.latitude, a.longitude], origin.confidence === 'predicted');
    if (destLL && a.latitude != null) MapView.drawRoute([a.latitude, a.longitude], destLL, true);

    let typeRow = db ? (db.flags.pia ? '비공개' : `${db.typeCode || '—'} — ${db.typeLong || '—'}${db.wtc ? ' · WTC ' + db.wtc : ''}`) : '조회 중…';
    let regRow = db ? (db.flags.pia ? '비공개' : (db.registration || '—')) : '조회 중…';
    let opRow = op ? `${op.name} (${op.code})${op.country ? ' ' + Countries.flagEmoji(op.country) + ' ' + op.country : ''}` : (Callsigns.operatorCode(a.callsign) ? '조회 중…' : '정기 항공편 아님 / 콜사인으로 추정 불가');

    const eta = dest.airport ? Predict.etaMinutes(a, dest.distanceKm) : null;
    const myLoc = App.getUserLocation();
    const fromMe = myLoc && a.latitude != null
      ? `${Units.distanceKm(Units.haversineKm(myLoc.lat, myLoc.lon, a.latitude, a.longitude), settings.unitSpeed)} · ${Math.round(Units.bearingDeg(myLoc.lat, myLoc.lon, a.latitude, a.longitude))}°`
      : null;

    $('detailBody').innerHTML = `
      ${flagRow(db)}
      <div class="kv"><b>등록부호</b><span>${regFlag} ${regRow}</span></div>
      <div class="kv"><b>기종</b><span>${typeRow}</span></div>
      <div class="kv"><b>운항사</b><span>${opRow}</span></div>
      <div class="kv"><b>ICAO24</b><span>${icao24}</span></div>
      <div class="kv"><b>등록국 추정</b><span>${countryFlag} ${a.originCountry || '—'}</span></div>
      <hr class="sep">
      <div class="kv"><b>상태</b><span>${phase.label}</span></div>
      <div class="kv"><b>고도</b><span>${Units.altitude(a.baroAltitude ?? a.geoAltitude, settings.unitAlt)}</span></div>
      <div class="kv"><b>속도</b><span>${Units.speed(a.velocity, settings.unitSpeed)}</span></div>
      <div class="kv"><b>방향</b><span>${a.trueTrack != null ? Math.round(a.trueTrack) + '°' : '—'}</span></div>
      <div class="kv"><b>수직속도</b><span>${Units.vrate(a.verticalRate, settings.unitAlt)}</span></div>
      <div class="kv"><b>스쿽</b><span>${a.squawk || '—'} ${Callsigns.squawkInfo(a.squawk) ? '⚠ ' + Callsigns.squawkInfo(a.squawk) : ''}</span></div>
      <div class="kv"><b>위치정보원</b><span>${['ADS-B', 'ASTERIX', 'MLAT', 'FLARM'][a.positionSource] || '—'}</span></div>
      <div class="kv"><b>최근 갱신</b><span>${Units.relTime(a.lastContact)}</span></div>
      ${fromMe ? `<div class="kv"><b>내 위치 기준</b><span>${fromMe}</span></div>` : ''}
      <hr class="sep">
      <h4 class="sec">출발지</h4>
      <div class="kv"><b>신뢰도</b><span>${confidenceLabel(origin.confidence)}</span></div>
      ${origin.airport ? `<div class="kv"><b>공항</b><span>${origin.airport.icao}${origin.airport.iata ? '/' + origin.airport.iata : ''} ${origin.airport.name}</span></div>` : ''}
      <p class="muted">${origin.note}</p>
      <h4 class="sec">목적지</h4>
      <div class="kv"><b>신뢰도</b><span>${confidenceLabel(dest.confidence)}</span></div>
      ${dest.airport ? `<div class="kv"><b>공항</b><span>${dest.airport.icao}${dest.airport.iata ? '/' + dest.airport.iata : ''} ${dest.airport.name}</span></div>
      <div class="kv"><b>남은 거리</b><span>${Units.distanceKm(dest.distanceKm, settings.unitSpeed)}</span></div>
      ${eta != null ? `<div class="kv"><b>예상 도착</b><span>약 ${Math.round(eta)}분 후 (직선 추정)</span></div>` : ''}` : ''}
      <p class="muted">${dest.note}</p>
      <hr class="sep">
      <h4 class="sec">고도 · 속도 · 수직속도 (이번 세션)</h4>
      <canvas class="spark" id="sparkAlt"></canvas>
      <canvas class="spark" id="sparkSpd"></canvas>
      <canvas class="spark" id="sparkVr"></canvas>
      <hr class="sep">
      <h4 class="sec">최근 기록된 비행 (전날 이전, 배치 처리)</h4>
      <div id="pastFlights" class="muted">불러오는 중…</div>
      <hr class="sep">
      <div class="row">
        <button class="btn" id="dWatch">${Storage.isWatched(icao24) ? '★ 관심목록에서 제거' : '☆ 관심목록 추가'}</button>
        <button class="btn" id="dCenter">지도 중심 이동</button>
      </div>
      ${op ? `<div class="row"><button class="btn" id="dFleet">${op.name} 소속만 보기</button></div>` : ''}
      <div class="row">
        <button class="btn" id="dShare">링크 공유</button>
        <button class="btn" id="dPlayback">궤적 재생</button>
      </div>
      <div class="row">
        <button class="btn" id="dGpx">GPX</button>
        <button class="btn" id="dKml">KML</button>
        <button class="btn" id="dCsv">CSV</button>
      </div>
      ${db && db.registration ? `<p class="muted"><a class="ext" target="_blank" rel="noopener" href="https://duckduckgo.com/?q=${encodeURIComponent(db.registration + ' aircraft registration')}">등록부호로 외부에서 더 찾아보기 ↗</a></p>` : ''}
    `;

    const trail = History.getMemTrail(icao24);
    Charts.sparkline($('sparkAlt'), trail.map(p => p.alt), { color: '#4da3ff' });
    Charts.sparkline($('sparkSpd'), trail.map(p => p.spd), { color: '#2de0c2' });
    Charts.sparkline($('sparkVr'), trail.map(p => p.vrate), { color: '#ffb020', zeroLine: true });

    $('dWatch').onclick = () => { Storage.toggleWatch(icao24, a.callsign || icao24); renderDetail(icao24); };
    $('dCenter').onclick = () => MapView.panTo(a.latitude, a.longitude);
    const fleetBtn = $('dFleet');
    if (fleetBtn) fleetBtn.onclick = () => { App.setSettings({ operatorFilter: op.code }); switchTab('filters'); openPanel('sidePanel'); toast(`${op.name} 소속 항공기만 표시`); };
    $('dShare').onclick = async () => {
      const link = App.buildPermalink(icao24);
      try { await navigator.clipboard.writeText(link); toast('링크를 복사했습니다'); }
      catch (e) { toast(link); }
    };
    $('dPlayback').onclick = () => startPlayback(icao24);
    $('dGpx').onclick = () => History.downloadText(`${icao24}.gpx`, History.toGPX(trail, a.callsign || icao24), 'application/gpx+xml');
    $('dKml').onclick = () => History.downloadText(`${icao24}.kml`, History.toKML(trail, a.callsign || icao24), 'application/vnd.google-earth.kml+xml');
    $('dCsv').onclick = () => History.downloadText(`${icao24}.csv`, History.toCSV(trail), 'text/csv');

    const beginT = Math.floor(Date.now() / 1000) - 2 * 86400, endT = Math.floor(Date.now() / 1000);
    OpenSky.fetchFlightsForAircraft(icao24, beginT, endT).then(flights => {
      const real = Predict.recentRealFlights(flights, icao24);
      $('pastFlights').innerHTML = real.length ? real.map(f => `
        <div class="aircraftRow" style="cursor:default">
          <span class="sub">${f.departureAirport || '?'} → ${f.arrivalAirport || '?'}</span>
          <span class="sub" style="margin-left:auto">${new Date(f.firstSeen * 1000).toLocaleDateString('ko-KR')}</span>
        </div>`).join('') : '<p class="muted">최근 2일 내 기록된 비행 없음 (배치 처리 특성상 오늘 비행은 다음날 반영)</p>';
    }).catch(() => { $('pastFlights').innerHTML = '<p class="muted">기록을 불러오지 못함 (요청 한도 또는 네트워크)</p>'; });
  }

  function startPlayback(icao24) {
    History.getPersistedTrail(icao24, 0).then(points => {
      if (!points.length) { toast('재생할 기록이 없습니다'); return; }
      openPanel('timeSlider');
      const slider = $('timeRange');
      slider.max = points.length - 1;
      slider.value = points.length - 1;
      const render = (i) => {
        const p = points[Math.round(i)];
        if (!p) return;
        $('timeSliderLabel').textContent = new Date(p.t * 1000).toLocaleString('ko-KR');
        MapView.panTo(p.lat, p.lon, MapView.currentZoom());
      };
      slider.oninput = () => render(slider.value);
      $('timePlayBtn').onclick = () => {
        if (playbackTimer) { clearInterval(playbackTimer); playbackTimer = null; $('timePlayBtn').textContent = '▶'; return; }
        $('timePlayBtn').textContent = '⏸';
        playbackTimer = setInterval(() => {
          let v = parseInt(slider.value, 10) + 1;
          if (v > points.length - 1) v = 0;
          slider.value = v; render(v);
        }, 200);
      };
      render(points.length - 1);
    });
  }

  function debounce(fn, ms) {
    let t;
    return (...args) => { clearTimeout(t); t = setTimeout(() => fn(...args), ms); };
  }

  async function doSearch(q) {
    const results = [];
    const query = q.trim().toUpperCase();
    if (query.length < 2) return results;
    for (const rec of App.getAllRecords()) {
      const a = rec.state;
      if (a.callsign && a.callsign.includes(query)) results.push({ kind: 'aircraft', icao24: a.icao24, label: a.callsign, sub: rec.db && rec.db.registration || a.icao24 });
      else if (a.icao24.includes(query)) results.push({ kind: 'aircraft', icao24: a.icao24, label: a.icao24, sub: a.callsign || '' });
      if (results.length >= 8) break;
    }
    if (results.length < 8) {
      const icao24 = await AircraftDb.findByRegistration(query);
      if (icao24) {
        const inView = App.getRecord(icao24);
        results.push({ kind: 'aircraft', icao24, label: query, sub: inView ? '현재 화면에 있음' : '현재 화면 밖(DB 기록)' });
      }
    }
    for (const ap of AirportsDb.search(query, 6)) {
      results.push({ kind: 'airport', label: `${ap.icao}${ap.iata ? '/' + ap.iata : ''}`, sub: ap.name, lat: ap.lat, lon: ap.lon });
    }
    return results;
  }

  function renderSearchResults(results) {
    const host = $('searchResults');
    if (!results.length) { host.hidden = true; return; }
    host.hidden = false;
    positionSearchResults();
    host.innerHTML = `<div class="aircraftList" style="padding:8px">${results.map((r, i) => `
      <div class="aircraftRow" data-i="${i}"><span class="cs">${r.label}</span><span class="sub">${r.sub}</span></div>
    `).join('')}</div>`;
    host.querySelectorAll('.aircraftRow').forEach((row, i) => {
      row.onclick = () => {
        const r = results[i];
        host.hidden = true;
        $('searchInput').value = '';
        if (r.kind === 'aircraft') {
          App.selectAircraft(r.icao24);
          const rec = App.getRecord(r.icao24);
          if (rec && rec.state.latitude != null) MapView.panTo(rec.state.latitude, rec.state.longitude);
          openPanel('detailPanel');
        } else {
          MapView.panTo(r.lat, r.lon, 9);
        }
      };
    });
  }

  function renderSettingsModal() {
    const s = Storage.getSettings();
    $('settingsBody').innerHTML = `
      <h4 class="sec">단위</h4>
      <div class="row"><label>고도</label>
        <div class="chipRow"><span class="chip ${s.unitAlt === 'ft' ? 'active' : ''}" data-k="unitAlt" data-v="ft">ft</span><span class="chip ${s.unitAlt === 'm' ? 'active' : ''}" data-k="unitAlt" data-v="m">m</span></div>
      </div>
      <div class="row"><label>속도</label>
        <div class="chipRow">${['kt', 'kmh', 'mph'].map(v => `<span class="chip ${s.unitSpeed === v ? 'active' : ''}" data-k="unitSpeed" data-v="${v}">${v}</span>`).join('')}</div>
      </div>
      <h4 class="sec">테마</h4>
      <div class="chipRow"><span class="chip ${s.theme === 'dark' ? 'active' : ''}" data-k="theme" data-v="dark">다크</span><span class="chip ${s.theme === 'light' ? 'active' : ''}" data-k="theme" data-v="light">라이트</span></div>
      <h4 class="sec">데이터 출처</h4>
      <p class="muted">실시간 위치: OpenSky Network (무료, 익명 접속, 하루 400 크레딧). 기종/등록/운항사: tar1090-db(Mictronics 등). 공항: OurAirports. 출발·목적지는 실시간 일정 데이터가 없어 대부분 추정이며, 신뢰도를 함께 표시합니다.</p>
      <h4 class="sec">단축키</h4>
      <p class="muted">/ 검색 · Esc 패널 닫기 · + / − 확대/축소 · ? 도움말</p>
    `;
    $('settingsBody').querySelectorAll('.chip').forEach(chip => {
      chip.onclick = () => {
        const k = chip.dataset.k, v = chip.dataset.v;
        App.setSettings({ [k]: v });
        if (k === 'theme') document.documentElement.setAttribute('data-theme', v);
        renderSettingsModal();
      };
    });
  }

  function init() {
    $('menuBtn').onclick = () => togglePanel('sidePanel');
    $('settingsBtn').onclick = () => { openPanel('settingsModal'); renderSettingsModal(); };
    document.querySelectorAll('[data-close]').forEach(btn => { btn.onclick = () => closePanel(btn.dataset.close); });
    document.querySelectorAll('#sideTabs .tabBtn').forEach(btn => { btn.onclick = () => switchTab(btn.dataset.tab); });
    openPanel('sidePanel');
    switchTab('filters');

    const searchInput = $('searchInput');
    searchInput.addEventListener('input', debounce(async () => {
      const results = await doSearch(searchInput.value);
      renderSearchResults(results);
    }, 220));
    searchInput.addEventListener('focus', () => {
      if (searchInput.value.length >= 2) { positionSearchResults(); $('searchResults').hidden = false; }
    });
    document.addEventListener('click', (e) => {
      if (!$('searchWrap').contains(e.target) && !$('searchResults').contains(e.target)) $('searchResults').hidden = true;
    });
    window.addEventListener('resize', () => {
      if (!$('searchResults').hidden) positionSearchResults();
      syncAlertBannerHeight();
    });

    App.onSelectionChange((icao24) => {
      if (icao24) { renderDetail(icao24); openPanel('detailPanel'); }
      else { closePanel('detailPanel'); MapView.clearTrail(); MapView.clearRoute(); }
    });
    App.onTick(() => {
      $('liveStats').textContent = App.getAllRecords().length + '대';
      Storage.bumpHourly(App.getAllRecords().length);
      if (activeTab === 'stats' && !$('sidePanel').hidden) renderStatsTab();
      if (activeTab === 'watchlist' && !$('sidePanel').hidden) renderWatchlistTab();
      const sel = App.getSelected();
      if (sel && !$('detailPanel').hidden) renderDetail(sel);
    });

    Alerts.on((evt) => {
      const s = Storage.getSettings();
      if (evt.type === 'emergency') {
        pushAlertBanner(`🚨 비상 코드 ${evt.squawk} — ${evt.message}: ${evt.callsign || evt.icao24}`, '');
        if (s.notifySound) beep();
      } else if (evt.type === 'watchlist_appeared') {
        pushAlertBanner(`관심목록 항공기 등장: ${evt.callsign || evt.icao24}`, 'warn', 8000);
        if (s.notifySound) beep();
      } else if (evt.type === 'watchlist_landed') {
        pushAlertBanner(`관심목록 항공기 착륙 추정: ${evt.callsign || evt.icao24}`, 'warn', 8000);
      } else if (evt.type === 'watchlist_departed') {
        pushAlertBanner(`관심목록 항공기 이륙 추정: ${evt.callsign || evt.icao24}`, 'warn', 8000);
      } else if (evt.type === 'proximity') {
        toast(`근접 알림: ${evt.callsign || evt.icao24} (${evt.distanceKm.toFixed(1)}km)`);
      } else if (evt.type === 'callsign_rule') {
        pushAlertBanner(`지정한 콜사인 등장: ${evt.callsign}`, 'warn', 8000);
        if (s.notifySound) beep();
      }
    });

    setInterval(() => {
      $('clockStatus').textContent = new Date().toUTCString().slice(17, 25) + ' UTC';
    }, 1000);

    document.addEventListener('keydown', (e) => {
      if (e.target.tagName === 'INPUT') {
        if (e.key === 'Escape') { $('searchResults').hidden = true; e.target.blur(); }
        return;
      }
      if (e.key === '/') { e.preventDefault(); $('searchInput').focus(); }
      else if (e.key === 'Escape') { closePanel('detailPanel'); closePanel('settingsModal'); }
      else if (e.key === '+' || e.key === '=') MapView.getMap().zoomIn();
      else if (e.key === '-') MapView.getMap().zoomOut();
      else if (e.key === '?') { openPanel('settingsModal'); renderSettingsModal(); }
    });
  }

  return { init, toast, updateStatus };
})();
