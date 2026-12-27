package com.vkeys.music;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 纯本地歌词韵脚与意象分析：内置常见韵脚字韵部查表 + 常见意象词词频统计，零网络、毫秒级。 */
final class LyricRhyme {

    static final class Result {
        String mainRhyme = "暂未识别明显统一韵脚";
        int rhymeRate = 0;
        String endCharsText = "—";
        String imageryText = "—";
        int validLines = 0;
    }

    private static final String[] GROUP_NAMES = {
            "言前辙（an / ian / uan 韵）", "江阳辙（ang / iang 韵）", "怀来辙（ai / uai 韵）",
            "遥条辙（ao / iao 韵）", "油求辙（ou / iu 韵）", "灰堆辙（ei / ui 韵）",
            "人辰辙（en / in / un 韵）", "中东辙（eng / ong / ing 韵）", "一七辙（i / ü 韵）",
            "姑苏辙（u 韵）", "梭波辙（o / uo / e 韵）", "发花辙（a / ia 韵）", "乜斜辙（ie / üe 韵）"
    };

    private static final String[] GROUP_CHARS = {
            "安看晚远烟天边年眼前间寒暖船脸念半满断浅眠关兰潭帆岸算短难慢伴散念软",
            "光长窗方唱想响忘凉香乡阳扬央巷浪忙藏伤望旁霜航狂茫江裳强墙庄装腔昂朗",
            "来开海爱白怀外彩台猜埋拆牌戴奈裁待赖快窄拍脉晒摆派拜窄寨",
            "到老好笑遥桥照高跑烧潮条飘跳抱靠刀草岛道少早宝貌消小妙挑扫桃帽傲",
            "走手头口后留秋愁舟游楼休酒旧瘦羞眸收柔柳流油候守透奏受右首",
            "回飞美醉泪北水归岁尾悲吹退随微眉黑累睡杯辉推围味非轨垂碎慧",
            "深心人尘分问春吻真沉门魂痕身音今琴信云村纯温临林森寻吟尽近寸昏轮奔",
            "梦风空声城红灯中冬松钟浓重痛涌懂孔虹峰影星醒听晴静情明名惊停瓶轻萤鹰冷等",
            "里雨鱼你起忆去曲绿语离衣溪西夕笔迷意诗时事知迟词思丝死地戏异集迹一期许旅句",
            "孤雾路苦土步舞无住书出初湖图枯木目入骨度幕哭读屋宿触束突呼浮湖",
            "歌河火落过说寞默波破锁脱阔活果朵娑萝弱惹阔磨坐做魔多",
            "花家沙画马下夏霞话怕涯牙疤纱咖嘛傻拉洒搭哈夸挂洼",
            "月雪别夜谢街灭斜蝶叶写解绝缺诀掠约跃结血野"
    };

    private static final String[] IMAGERY_WORDS = {
            "夜", "雨", "风", "月", "星", "海", "梦", "光", "云", "花", "心", "泪",
            "城", "街", "酒", "烟", "山", "河", "远方", "青春", "时间", "思念", "孤独",
            "温柔", "天空", "彩虹", "烟火", "沙漠", "森林", "夕阳", "黎明", "黄昏", "宇宙"
    };

    private static Map<Character, Integer> CHAR_TO_GROUP;

    private LyricRhyme() {
    }

    private static synchronized Map<Character, Integer> charMap() {
        if (CHAR_TO_GROUP != null) return CHAR_TO_GROUP;
        Map<Character, Integer> m = new HashMap<>();
        for (int g = 0; g < GROUP_CHARS.length; g++) {
            String s = GROUP_CHARS[g];
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (!m.containsKey(c)) m.put(c, g);
            }
        }
        CHAR_TO_GROUP = m;
        return m;
    }

    static Result analyze(List<LrcLine> lines) {
        Result r = new Result();
        if (lines == null || lines.isEmpty()) return r;
        Map<Character, Integer> map = charMap();
        int[] groupCounts = new int[GROUP_NAMES.length];
        Map<Integer, List<Character>> groupChars = new HashMap<>();
        StringBuilder fullText = new StringBuilder();

        for (LrcLine line : lines) {
            if (line == null || line.text == null) continue;
            String t = line.text.trim();
            fullText.append(t).append('\n');
            Character last = lastHanChar(t);
            if (last == null) continue;
            Integer g = map.get(last);
            if (g == null) continue;
            r.validLines++;
            groupCounts[g]++;
            List<Character> list = groupChars.get(g);
            if (list == null) { list = new ArrayList<>(); groupChars.put(g, list); }
            if (!list.contains(last) && list.size() < 14) list.add(last);
        }

        int bestG = -1, bestCount = 0;
        for (int g = 0; g < groupCounts.length; g++) {
            if (groupCounts[g] > bestCount) { bestCount = groupCounts[g]; bestG = g; }
        }
        if (bestG >= 0 && bestCount >= 2 && r.validLines > 0) {
            r.mainRhyme = GROUP_NAMES[bestG];
            r.rhymeRate = Math.min(100, Math.round(bestCount * 100f / Math.max(1, r.validLines)));
            StringBuilder cs = new StringBuilder();
            for (Character c : groupChars.get(bestG)) {
                if (cs.length() > 0) cs.append(" · ");
                cs.append(c);
            }
            r.endCharsText = cs.toString();
        } else {
            r.rhymeRate = r.validLines > 0 ? Math.min(40, Math.round(bestCount * 100f / r.validLines)) : 0;
        }

        String text = fullText.toString();
        Map<String, Integer> counts = new HashMap<>();
        for (String w : IMAGERY_WORDS) {
            int c = 0, from = 0;
            while ((from = text.indexOf(w, from)) >= 0) { c++; from += w.length(); }
            if (c > 0) counts.put(w, c);
        }
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(counts.entrySet());
        sorted.sort((a, b) -> b.getValue().compareTo(a.getValue()));
        StringBuilder im = new StringBuilder();
        for (int i = 0; i < Math.min(6, sorted.size()); i++) {
            if (im.length() > 0) im.append("   ");
            im.append(sorted.get(i).getKey()).append(" ×").append(sorted.get(i).getValue());
        }
        r.imageryText = im.length() > 0 ? im.toString() : "意象分布较分散";
        return r;
    }

    private static Character lastHanChar(String text) {
        if (text == null) return null;
        String t = text.replaceAll("[\\s，。！？!?、…”\"’'）)\\]】》～~—…·.,]+$", "").trim();
        if (t.isEmpty()) return null;
        char c = t.charAt(t.length() - 1);
        return (c >= 0x4E00 && c <= 0x9FFF) ? c : null;
    }
}
