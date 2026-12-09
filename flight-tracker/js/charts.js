const Charts = (() => {
  function sparkline(canvas, values, opts = {}) {
    if (!canvas || !values || !values.length) return;
    const dpr = window.devicePixelRatio || 1;
    const w = canvas.clientWidth || 300, h = canvas.clientHeight || 64;
    canvas.width = w * dpr; canvas.height = h * dpr;
    const ctx = canvas.getContext('2d');
    ctx.scale(dpr, dpr);
    ctx.clearRect(0, 0, w, h);
    const nums = values.filter(v => v != null);
    if (!nums.length) return;
    let min = Math.min(...nums), max = Math.max(...nums);
    if (min === max) { min -= 1; max += 1; }
    const pad = 4;
    const stepX = (w - pad * 2) / Math.max(1, values.length - 1);
    ctx.beginPath();
    let started = false;
    values.forEach((v, i) => {
      if (v == null) return;
      const x = pad + i * stepX;
      const y = h - pad - ((v - min) / (max - min)) * (h - pad * 2);
      if (!started) { ctx.moveTo(x, y); started = true; } else { ctx.lineTo(x, y); }
    });
    ctx.strokeStyle = opts.color || '#4da3ff';
    ctx.lineWidth = 1.6;
    ctx.stroke();
    if (opts.fill) {
      ctx.lineTo(pad + (values.length - 1) * stepX, h - pad);
      ctx.lineTo(pad, h - pad);
      ctx.closePath();
      ctx.fillStyle = opts.fill;
      ctx.fill();
    }
    if (opts.zeroLine && min < 0 && max > 0) {
      const y0 = h - pad - ((0 - min) / (max - min)) * (h - pad * 2);
      ctx.strokeStyle = 'rgba(255,255,255,.2)';
      ctx.lineWidth = 1;
      ctx.beginPath(); ctx.moveTo(pad, y0); ctx.lineTo(w - pad, y0); ctx.stroke();
    }
  }

  return { sparkline };
})();
