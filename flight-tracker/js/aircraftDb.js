const AircraftDb = (() => {
  const DATA_BASE = 'data/';
  const shardCache = new Map();
  let operators = null;
  let aircraftTypes = null;
  let regIndex = null;
  let regIndexLoading = null;

  async function init() {
    const [ops, types] = await Promise.all([
      GzJson.fetchJson(DATA_BASE + 'operators.json.gz'),
      GzJson.fetchJson(DATA_BASE + 'aircraft-types.json.gz'),
    ]);
    operators = ops || {};
    aircraftTypes = types || {};
  }

  async function shardFor(icao24) {
    const prefix = icao24.slice(0, 2).toUpperCase();
    if (shardCache.has(prefix)) return shardCache.get(prefix);
    const p = GzJson.fetchJson(`${DATA_BASE}aircraft/${prefix}.json.gz`).then(d => d || {});
    shardCache.set(prefix, p);
    return p;
  }

  function decodeFlags(flagStr) {
    const f = { military: false, pia: false, ladd: false };
    if (!flagStr) return f;
    if (flagStr === '0010') { f.pia = true; return f; }
    if (flagStr[0] === '1') f.military = true;
    if (flagStr.length === 4 && flagStr[3] === '1') f.ladd = true;
    return f;
  }

  async function lookup(icao24) {
    if (!icao24) return null;
    const key = icao24.toUpperCase();
    const shard = await shardFor(key);
    const suffix = key.slice(2);
    const entry = shard[suffix];
    const flags = decodeFlags(entry ? entry[2] : null);
    if (flags.pia) {
      return { icao24: key, registration: null, typeCode: null, typeLong: null, wtc: null, flags, found: !!entry };
    }
    const typeCode = entry ? entry[1] : null;
    const typeInfo = typeCode ? aircraftTypes[typeCode] : null;
    return {
      icao24: key,
      registration: entry ? entry[0] : null,
      typeCode,
      typeLong: (entry && entry[3]) || (typeInfo ? typeInfo[0] : null) || typeCode,
      wtc: typeInfo ? typeInfo[2] : null,
      typeDescriptor: typeInfo ? typeInfo[1] : null,
      flags,
      found: !!entry,
    };
  }

  function operatorInfo(code) {
    if (!code || !operators) return null;
    const o = operators[code];
    if (!o) return null;
    return { code, name: o.n, country: o.c, radio: o.r };
  }

  async function ensureRegIndex() {
    if (regIndex) return regIndex;
    if (!regIndexLoading) {
      regIndexLoading = GzJson.fetchJson(DATA_BASE + 'reg-index.json.gz').then(d => { regIndex = d || {}; return regIndex; });
    }
    return regIndexLoading;
  }

  async function findByRegistration(reg) {
    const idx = await ensureRegIndex();
    const key = (reg || '').toUpperCase().replace(/[-\s]/g, '');
    return idx[key] || null;
  }

  function typeLongName(typeCode) {
    const t = aircraftTypes[typeCode];
    return t ? t[0] : typeCode;
  }

  return { init, lookup, operatorInfo, findByRegistration, typeLongName, decodeFlags };
})();
