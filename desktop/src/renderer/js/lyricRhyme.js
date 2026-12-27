window.LyricRhyme = (function () {
  const GROUP_NAMES = [
    '言前辙（an / ian / uan 韵）', '江阳辙（ang / iang 韵）', '怀来辙（ai / uai 韵）',
    '遥条辙（ao / iao 韵）', '油求辙（ou / iu 韵）', '灰堆辙（ei / ui 韵）',
    '人辰辙（en / in / un 韵）', '中东辙（eng / ong / ing 韵）', '一七辙（i / ü 韵）',
    '姑苏辙（u 韵）', '梭波辙（o / uo / e 韵）', '发花辙（a / ia 韵）', '乜斜辙（ie / üe 韵）'
  ];
  const GROUP_CHARS = [
    '安看晚远烟天边年眼前间寒暖船脸念半满断浅眠关兰潭帆岸算短难慢伴散念软',
    '光长窗方唱想响忘凉香乡阳扬央巷浪忙藏伤望旁霜航狂茫江裳强墙庄装腔昂朗',
    '来开海爱白怀外彩台猜埋拆牌戴奈裁待赖快窄拍脉晒摆派拜窄寨',
    '到老好笑遥桥照高跑烧潮条飘跳抱靠刀草岛道少早宝貌消小妙挑扫桃帽傲',
    '走手头口后留秋愁舟游楼休酒旧瘦羞眸收柔柳流油候守透奏受右首',
    '回飞美醉泪北水归岁尾悲吹退随微眉黑累睡杯辉推围味非轨垂碎慧',
    '深心人尘分问春吻真沉门魂痕身音今琴信云村纯温临林森寻吟尽近寸昏轮奔',
    '梦风空声城红灯中冬松钟浓重痛涌懂孔虹峰影星醒听晴静情明名惊停瓶轻萤鹰冷等',
    '里雨鱼你起忆去曲绿语离衣溪西夕笔迷意诗时事知迟词思丝死地戏异集迹一期许旅句',
    '孤雾路苦土步舞无住书出初湖图枯木目入骨度幕哭读屋宿触束突呼浮湖',
    '歌河火落过说寞默波破锁脱阔活果朵娑萝弱惹阔磨坐做魔多',
    '花家沙画马下夏霞话怕涯牙疤纱咖嘛傻拉洒搭哈夸挂洼',
    '月雪别夜谢街灭斜蝶叶写解绝缺诀掠约跃结血野'
  ];
  const IMAGERY = ['夜','雨','风','月','星','海','梦','光','云','花','心','泪','城','街','酒','烟','山','河','远方','青春','时间','思念','孤独','温柔','天空','彩虹','烟火','沙漠','森林','夕阳','黎明','黄昏','宇宙'];
  let map = null;
  function charMap() {
    if (map) return map;
    map = new Map();
    GROUP_CHARS.forEach((s, g) => { for (const ch of s) if (!map.has(ch)) map.set(ch, g); });
    return map;
  }
  function analyze(lines) {
    const r = { mainRhyme: '暂未识别明显统一韵脚', rhymeRate: 0, endCharsText: '—', imageryText: '意象分布较分散', validLines: 0 };
    if (!lines || !lines.length) return r;
    const cmap = charMap();
    const gc = new Array(GROUP_NAMES.length).fill(0);
    const gchars = new Map();
    let full = '';
    for (const l of lines) {
      const t = String(l.text || '').trim();
      if (!t) continue;
      full += t + '\n';
      const clean = t.replace(/[\s，。！？!?、…”"’'）)\]】》～~—…·.,]+$/g, '');
      if (!clean) continue;
      const last = clean[clean.length - 1];
      if (last < '一' || last > '龿') continue;
      const g = cmap.get(last);
      if (g === undefined) continue;
      r.validLines++;
      gc[g]++;
      if (!gchars.has(g)) gchars.set(g, []);
      const arr = gchars.get(g);
      if (!arr.includes(last) && arr.length < 14) arr.push(last);
    }
    let bestG = -1, bestC = 0;
    gc.forEach((c, g) => { if (c > bestC) { bestC = c; bestG = g; } });
    if (bestG >= 0 && bestC >= 2 && r.validLines > 0) {
      r.mainRhyme = GROUP_NAMES[bestG];
      r.rhymeRate = Math.min(100, Math.round(bestC * 100 / Math.max(1, r.validLines)));
      r.endCharsText = (gchars.get(bestG) || []).join(' · ');
    } else {
      r.rhymeRate = r.validLines > 0 ? Math.min(40, Math.round(bestC * 100 / r.validLines)) : 0;
    }
    const counts = [];
    for (const w of IMAGERY) {
      let c = 0, from = 0;
      while ((from = full.indexOf(w, from)) >= 0) { c++; from += w.length; }
      if (c > 0) counts.push([w, c]);
    }
    counts.sort((a, b) => b[1] - a[1]);
    if (counts.length) r.imageryText = counts.slice(0, 6).map(x => x[0] + ' ×' + x[1]).join('   ');
    return r;
  }
  return { analyze };
})();
