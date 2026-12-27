package com.vkeys.music;

import java.util.Calendar;

/**
 * 元旦彩蛋的时间窗口判定：12月31日 20:00（含）至次年1月2日 00:00（不含）。
 *
 * <p>窗口外隐藏首页入口；仅保留关于页连点版本号 3 次的隐藏测试口。</p>
 */
final class NewYearEgg {

    private NewYearEgg() {
    }

    static boolean inWindow() {
        long now = System.currentTimeMillis();
        Calendar nowCal = Calendar.getInstance();
        nowCal.setTimeInMillis(now);
        int year = nowCal.get(Calendar.YEAR);
        int startYear = nowCal.get(Calendar.MONTH) == Calendar.JANUARY ? year - 1 : year;

        Calendar start = Calendar.getInstance();
        start.clear();
        start.set(startYear, Calendar.DECEMBER, 31, 20, 0, 0);

        Calendar end = Calendar.getInstance();
        end.clear();
        end.set(startYear + 1, Calendar.JANUARY, 2, 0, 0, 0);

        return now >= start.getTimeInMillis() && now < end.getTimeInMillis();
    }
}
