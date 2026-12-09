const MapView = (() => {
  const TILE_LAYERS = {
    dark: { url: 'https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_Dark_Gray_Base/MapServer/tile/{z}/{y}/{x}', attribution: '&copy; Esri, HERE, Garmin, FAO, NOAA, USGS', maxZoom: 16 },
    light: { url: 'https://server.arcgisonline.com/ArcGIS/rest/services/Canvas/World_Light_Gray_Base/MapServer/tile/{z}/{y}/{x}', attribution: '&copy; Esri, HERE, Garmin, FAO, NOAA, USGS', maxZoom: 16 },
    osm: { url: 'https://tile.openstreetmap.org/{z}/{x}/{y}.png', attribution: '&copy; OpenStreetMap contributors', maxZoom: 19 },
    satellite: { url: 'https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}', attribution: 'Esri, Maxar, Earthstar Geographics', maxZoom: 19 },
  };

  let map, tileLayer, clusterGroup, markers = new Map();
  let trailLayer, routeLayer, airportLayer, heatLayer, terminatorLayer, geofenceLayer;
  let selectCb = () => {};
  let moveCb = () => {};
  let visibleFilter = () => true;
  let selectedIcao24 = null;
  let geofenceMode = false, geofenceStart = null, geofenceRect = null;
  let geofenceCb = () => {};

  function colorForAltitude(altM) {
    if (altM == null) return '#9fb0c3';
    if (altM < 0) return '#9fb0c3';
    const bands = [
      [0, '#ff6b6b'], [1000, '#ffa94d'], [3000, '#ffd43b'],
      [6000, '#69db7c'], [9000, '#3bc9db'], [11000, '#4dabf7'], [99999, '#9775fa'],
    ];
    for (const [thresh, color] of bands) if (altM < thresh) return color;
    return '#9775fa';
  }

  function planeSvg(color, isSelected, isMilitary) {
    const stroke = isSelected ? '#fff' : 'rgba(0,0,0,.35)';
    const sw = isSelected ? 1.6 : 0.8;
    const fill = isMilitary ? '#ff7a59' : color;
    return `<svg width="26" height="26" viewBox="0 0 24 24" class="plane-icon">
      <path d="M12 1 L14.6 9.5 L22.5 13.5 L14.6 13 L13.3 20 L16 22.5 L12 21.3 L8 22.5 L10.7 20 L9.4 13 L1.5 13.5 L9.4 9.5 Z"
      fill="${fill}" stroke="${stroke}" stroke-width="${sw}"/></svg>`;
  }

  function makeIcon(color, isSelected, isMilitary) {
    return L.divIcon({
      html: planeSvg(color, isSelected, isMilitary),
      className: 'leaflet-div-icon-plane',
      iconSize: [26, 26], iconAnchor: [13, 13],
    });
  }

  function init(containerId, styleName) {
    map = L.map(containerId, { zoomControl: false, worldCopyJump: true, minZoom: 2, maxBoundsViscosity: 0.6 });
    map.setView([20, 10], 3);
    L.control.zoom({ position: 'bottomright' }).addTo(map);
    setTileStyle(styleName || 'dark');

    clusterGroup = L.markerClusterGroup({
      disableClusteringAtZoom: 9, maxClusterRadius: 50, spiderfyOnMaxZoom: true, chunkedLoading: true,
    });
    map.addLayer(clusterGroup);

    trailLayer = L.layerGroup().addTo(map);
    routeLayer = L.layerGroup().addTo(map);
    airportLayer = L.layerGroup();
    heatLayer = L.layerGroup();
    terminatorLayer = L.layerGroup();
    geofenceLayer = L.layerGroup().addTo(map);

    let moveTimer = null;
    map.on('moveend zoomend', () => {
      clearTimeout(moveTimer);
      moveTimer = setTimeout(() => moveCb(getBBox(), map.getZoom()), 250);
    });
    map.on('click', (e) => {
      if (geofenceMode) handleGeofenceClick(e);
    });
    return map;
  }

  function setTileStyle(name) {
    const def = TILE_LAYERS[name] || TILE_LAYERS.dark;
    if (tileLayer) map.removeLayer(tileLayer);
    tileLayer = L.tileLayer(def.url, { attribution: def.attribution, maxZoom: def.maxZoom, crossOrigin: true });
    tileLayer.addTo(map);
    map.getContainer().classList.toggle('light-tiles', name === 'light' || name === 'satellite');
  }

  function getBBox() {
    const b = map.getBounds();
    return {
      lamin: Math.max(-90, b.getSouth()), lamax: Math.min(90, b.getNorth()),
      lomin: Math.max(-180, b.getWest()), lomax: Math.min(180, b.getEast()),
    };
  }

  function onSelect(cb) { selectCb = cb; }
  function onMove(cb) { moveCb = cb; }
  function setVisibleFilter(fn) { visibleFilter = fn; }

  function upsertAircraft(a, extra) {
    const show = visibleFilter(a, extra);
    let m = markers.get(a.icao24);
    if (!show) {
      if (m) { clusterGroup.removeLayer(m); markers.delete(a.icao24); }
      return;
    }
    const color = colorForAltitude(a.baroAltitude ?? a.geoAltitude);
    const isSel = a.icao24 === selectedIcao24;
    const isMil = extra && extra.military;
    if (!m) {
      if (a.latitude == null || a.longitude == null) return;
      m = L.marker([a.latitude, a.longitude], { icon: makeIcon(color, isSel, isMil), rotationAngle: a.trueTrack || 0, rotationOrigin: 'center center' });
      m.on('click', () => selectCb(a.icao24));
      m.bindTooltip(a.callsign || a.icao24, { className: 'plane-label', direction: 'right', offset: [8, 0] });
      clusterGroup.addLayer(m);
      markers.set(a.icao24, m);
    } else {
      if (a.latitude != null && a.longitude != null) m.setLatLng([a.latitude, a.longitude]);
      if (m.setRotationAngle && a.trueTrack != null) m.setRotationAngle(a.trueTrack);
      m.setIcon(makeIcon(color, isSel, isMil));
      const tip = m.getTooltip();
      if (tip) m.setTooltipContent(a.callsign || a.icao24);
    }
  }

  function removeAircraft(icao24) {
    const m = markers.get(icao24);
    if (m) { clusterGroup.removeLayer(m); markers.delete(icao24); }
  }

  function setSelected(icao24, aircraftLookup) {
    const prev = selectedIcao24;
    selectedIcao24 = icao24;
    if (prev && markers.has(prev)) refreshIcon(prev, aircraftLookup(prev));
    if (icao24 && markers.has(icao24)) refreshIcon(icao24, aircraftLookup(icao24));
  }

  function refreshIcon(icao24, a) {
    const m = markers.get(icao24);
    if (!m || !a) return;
    const color = colorForAltitude(a.baroAltitude ?? a.geoAltitude);
    m.setIcon(makeIcon(color, icao24 === selectedIcao24, a._military));
  }

  function panTo(lat, lon, zoom) {
    map.setView([lat, lon], zoom || Math.max(map.getZoom(), 9));
  }

  function drawTrail(points, color = '#4da3ff') {
    trailLayer.clearLayers();
    const latlngs = points.filter(p => p.lat != null).map(p => [p.lat, p.lon]);
    if (latlngs.length > 1) {
      L.polyline(latlngs, { color, weight: 2, opacity: 0.8 }).addTo(trailLayer);
    }
  }

  function clearTrail() { trailLayer.clearLayers(); }

  function drawRoute(fromLatLon, toLatLon, predicted) {
    if (!fromLatLon || !toLatLon) return;
    const line = L.polyline([fromLatLon, toLatLon], {
      color: predicted ? '#ffb020' : '#2de0c2', weight: 2, dashArray: predicted ? '4,6' : null, opacity: 0.85,
    }).addTo(routeLayer);
    return line;
  }

  function clearRoute() { routeLayer.clearLayers(); }

  function showAirports(airportObjs, zoom) {
    airportLayer.clearLayers();
    const showLabels = zoom >= 7;
    for (const ap of airportObjs) {
      const marker = L.circleMarker([ap.lat, ap.lon], { radius: ap.iata ? 4 : 2.5, color: '#fff', weight: 1, fillColor: '#4da3ff', fillOpacity: 0.9 });
      if (showLabels) marker.bindTooltip(`${ap.icao}${ap.iata ? '/' + ap.iata : ''} ${ap.name}`, { direction: 'top', className: 'plane-label' });
      marker.addTo(airportLayer);
    }
  }

  function setLayerVisible(name, visible) {
    const layer = { airports: airportLayer, heat: heatLayer, terminator: terminatorLayer }[name];
    if (!layer) return;
    if (visible) map.addLayer(layer); else map.removeLayer(layer);
  }

  function renderHeat(bins) {
    heatLayer.clearLayers();
    let max = 1;
    bins.forEach(v => { if (v > max) max = v; });
    bins.forEach((count, key) => {
      const [lat, lon] = key.split(',').map(Number);
      const intensity = Math.min(1, count / max);
      L.circleMarker([lat / 2, lon / 2], {
        radius: 10 + intensity * 14, stroke: false, fillColor: '#ff6b6b', fillOpacity: 0.08 + intensity * 0.25,
      }).addTo(heatLayer);
    });
  }

  function solarSubpoint(date) {
    const rad = Math.PI / 180;
    const dayMs = 86400000;
    const J2000 = new Date('2000-01-01T12:00:00Z').getTime();
    const d = (date.getTime() - J2000) / dayMs;
    const meanLon = (280.46 + 0.9856474 * d) % 360;
    const meanAnom = (357.528 + 0.9856003 * d) % 360;
    const eclLon = meanLon + 1.915 * Math.sin(meanAnom * rad) + 0.02 * Math.sin(2 * meanAnom * rad);
    const oblq = 23.439 - 0.0000004 * d;
    const decl = Math.asin(Math.sin(oblq * rad) * Math.sin(eclLon * rad)) / rad;
    const gmst = (280.46061837 + 360.98564736629 * d) % 360;
    const lon = ((meanLon - gmst + 540) % 360) - 180;
    return { lat: decl, lon };
  }

  function renderTerminator() {
    terminatorLayer.clearLayers();
    const sun = solarSubpoint(new Date());
    const pts = [];
    for (let i = 0; i <= 360; i += 2) {
      const lonOffset = i - 180;
      const lon = sun.lon + lonOffset;
      const hourAngle = lonOffset * Math.PI / 180;
      const declRad = sun.lat * Math.PI / 180;
      const lat = Math.atan(-Math.cos(hourAngle) / Math.tan(declRad || 0.0001)) * 180 / Math.PI;
      pts.push([lat, ((lon + 540) % 360) - 180]);
    }
    L.polyline(pts, { color: '#ffd43b', weight: 1.5, dashArray: '3,5', opacity: 0.7 }).addTo(terminatorLayer);
    const nightSide = sun.lat >= 0 ? [[-90, -180], ...pts, [-90, 180]] : [[90, -180], ...pts, [90, 180]];
    L.polygon(nightSide, { color: 'transparent', fillColor: '#000', fillOpacity: 0.18 }).addTo(terminatorLayer);
  }

  function setGeofenceMode(on, cb) {
    geofenceMode = on;
    geofenceCb = cb || (() => {});
    map.getContainer().style.cursor = on ? 'crosshair' : '';
    if (!on) { geofenceStart = null; }
  }

  function handleGeofenceClick(e) {
    if (!geofenceStart) {
      geofenceStart = e.latlng;
      geofenceLayer.clearLayers();
    } else {
      const bounds = L.latLngBounds(geofenceStart, e.latlng);
      geofenceLayer.clearLayers();
      geofenceRect = L.rectangle(bounds, { color: '#4da3ff', weight: 2, fillOpacity: 0.08 }).addTo(geofenceLayer);
      geofenceCb(bounds);
      geofenceStart = null;
      setGeofenceMode(false);
    }
  }

  function clearGeofence() { geofenceLayer.clearLayers(); geofenceRect = null; }
  function getGeofenceBounds() { return geofenceRect ? geofenceRect.getBounds() : null; }

  function getMap() { return map; }
  function currentZoom() { return map.getZoom(); }

  return {
    init, setTileStyle, getBBox, onSelect, onMove, setVisibleFilter,
    upsertAircraft, removeAircraft, setSelected, panTo,
    drawTrail, clearTrail, drawRoute, clearRoute,
    showAirports, setLayerVisible, renderHeat, renderTerminator,
    setGeofenceMode, clearGeofence, getGeofenceBounds,
    getMap, currentZoom, colorForAltitude,
  };
})();
