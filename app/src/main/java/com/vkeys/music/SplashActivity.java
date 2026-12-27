package com.vkeys.music;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.Random;

/**
 * 冷启动开屏：从内置的 12 张图里随机挑一张铺满屏幕，底部配一句随机诗句，停留约 1 秒后淡入首页。
 * 停留期间在后台做启动预加载（本地流代理、B 站指纹、热歌榜数据），让首页首屏更快。
 */
public class SplashActivity extends Activity {

    private static final long HOLD_MS = 1050L;

    private static final int[] IMAGES = {
            R.drawable.splash_01, R.drawable.splash_02, R.drawable.splash_03, R.drawable.splash_04,
            R.drawable.splash_05, R.drawable.splash_06, R.drawable.splash_07, R.drawable.splash_08,
            R.drawable.splash_09, R.drawable.splash_10, R.drawable.splash_11, R.drawable.splash_12,
            R.drawable.splash_13, R.drawable.splash_14, R.drawable.splash_15, R.drawable.splash_16,
            R.drawable.splash_17, R.drawable.splash_18, R.drawable.splash_19, R.drawable.splash_20,
            R.drawable.splash_21, R.drawable.splash_22, R.drawable.splash_23, R.drawable.splash_24,
            R.drawable.splash_25, R.drawable.splash_26, R.drawable.splash_27, R.drawable.splash_28,
            R.drawable.splash_29, R.drawable.splash_30, R.drawable.splash_31
    };

    private static final String[] POEMS = {
            "夜色温柔，晚风替我把歌单翻到下一页。", "耳机一戴，人间值得。", "愿你在旋律里，遇见另一个自己。",
            "山有木兮木有枝，心悦君兮君不知。", "人生若只如初见，何事秋风悲画扇。", "海上月是天上月，眼前人是心上人。",
            "晚来天欲雪，能饮一杯无。", "春风十里，不如你。", "今夜偏知春气暖，虫声新透绿窗纱。",
            "愿你遍历山河，仍觉人间值得。", "凡是过往，皆为序章。", "万物皆有裂痕，那是光照进来的地方。",
            "愿有岁月可回首，且以深情共白头。", "落霞与孤鹜齐飞，秋水共长天一色。", "长夜漫漫，幸好有歌。",
            "此曲只应天上有，人间能得几回闻。", "春风得意马蹄疾，一日看尽长安花。", "众里寻他千百度，蓦然回首，那人却在，灯火阑珊处。",
            "衣带渐宽终不悔，为伊消得人憔悴。", "曾经沧海难为水，除却巫山不是云。", "两情若是久长时，又岂在朝朝暮暮。",
            "问君能有几多愁？恰似一江春水向东流。", "春花秋月何时了，往事知多少。", "明月几时有？把酒问青天。",
            "但愿人长久，千里共婵娟。", "人有悲欢离合，月有阴晴圆缺。", "我寄愁心与明月，随君直到夜郎西。",
            "举杯邀明月，对影成三人。", "长风破浪会有时，直挂云帆济沧海。", "天生我材必有用，千金散尽还复来。",
            "仰天大笑出门去，我辈岂是蓬蒿人。", "行到水穷处，坐看云起时。", "大漠孤烟直，长河落日圆。",
            "空山新雨后，天气晚来秋。", "明月松间照，清泉石上流。", "竹喧归浣女，莲动下渔舟。",
            "江流天地外，山色有无中。", "春江潮水连海平，海上明月共潮生。", "不知江月待何人，但见长江送流水。",
            "人生代代无穷已，江月年年望相似。", "桃花潭水深千尺，不及汪伦送我情。", "孤帆远影碧空尽，唯见长江天际流。",
            "两岸猿声啼不住，轻舟已过万重山。", "飞流直下三千尺，疑是银河落九天。", "会当凌绝顶，一览众山小。",
            "沉舟侧畔千帆过，病树前头万木春。", "晴空一鹤排云上，便引诗情到碧霄。", "自古逢秋悲寂寥，我言秋日胜春朝。",
            "山重水复疑无路，柳暗花明又一村。", "纸上得来终觉浅，绝知此事要躬行。", "问渠那得清如许？为有源头活水来。",
            "等闲识得东风面，万紫千红总是春。", "沾衣欲湿杏花雨，吹面不寒杨柳风。", "小楼一夜听春雨，深巷明朝卖杏花。",
            "一川烟草，满城风絮，梅子黄时雨。", "无可奈何花落去，似曾相识燕归来。", "昨夜西风凋碧树，独上高楼，望尽天涯路。",
            "流光容易把人抛，红了樱桃，绿了芭蕉。", "人生如逆旅，我亦是行人。", "人间有味是清欢。",
            "此心安处是吾乡。", "一蓑烟雨任平生。", "回首向来萧瑟处，归去，也无风雨也无晴。",
            "醉后不知天在水，满船清梦压星河。", "山中何事？松花酿酒，春水煎茶。", "春水碧于天，画船听雨眠。",
            "夜阑卧听风吹雨，铁马冰河入梦来。", "星垂平野阔，月涌大江流。", "东风夜放花千树，更吹落、星如雨。",
            "去年元夜时，花市灯如昼。", "月上柳梢头，人约黄昏后。", "天阶夜色凉如水，卧看牵牛织女星。",
            "银烛秋光冷画屏，轻罗小扇扑流萤。", "稻花香里说丰年，听取蛙声一片。", "七八个星天外，两三点雨山前。",
            "云想衣裳花想容，春风拂槛露华浓。", "人生得意须尽欢，莫使金樽空对月。", "黄河之水天上来，奔流到海不复回。",
            "孤舟蓑笠翁，独钓寒江雪。", "柴门闻犬吠，风雪夜归人。", "莫愁前路无知己，天下谁人不识君。",
            "海内存知己，天涯若比邻。", "欲穷千里目，更上一层楼。", "白日依山尽，黄河入海流。",
            "野旷天低树，江清月近人。", "绿蚁新醅酒，红泥小火炉。", "天街小雨润如酥，草色遥看近却无。",
            "最是一年春好处，绝胜烟柳满皇都。", "乱花渐欲迷人眼，浅草才能没马蹄。", "接天莲叶无穷碧，映日荷花别样红。",
            "疏影横斜水清浅，暗香浮动月黄昏。", "梅须逊雪三分白，雪却输梅一段香。", "忽如一夜春风来，千树万树梨花开。",
            "北风卷地白草折，胡天八月即飞雪。", "山回路转不见君，雪上空留马行处。", "千山鸟飞绝，万径人踪灭。",
            "谁家玉笛暗飞声，散入春风满洛城。", "此夜曲中闻折柳，何人不起故园情。", "锦瑟无端五十弦，一弦一柱思华年。",
            "身无彩凤双飞翼，心有灵犀一点通。", "春蚕到死丝方尽，蜡炬成灰泪始干。", "夕阳无限好，只是近黄昏。",
            "何当共剪西窗烛，却话巴山夜雨时。", "君问归期未有期，巴山夜雨涨秋池。", "天长地久有时尽，此恨绵绵无绝期。",
            "在天愿作比翼鸟，在地愿为连理枝。", "同是天涯沦落人，相逢何必曾相识。", "大弦嘈嘈如急雨，小弦切切如私语。",
            "嘈嘈切切错杂弹，大珠小珠落玉盘。", "间关莺语花底滑，幽咽泉流冰下难。", "别有幽愁暗恨生，此时无声胜有声。",
            "座中泣下谁最多？江州司马青衫湿。", "千呼万唤始出来，犹抱琵琶半遮面。", "转轴拨弦三两声，未成曲调先有情。"
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean navigated = false;

    private final Runnable goHome = this::openHome;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_splash);

        Random random = new Random();
        ImageView image = findViewById(R.id.splashImage);
        image.setImageResource(IMAGES[random.nextInt(IMAGES.length)]);
        TextView poem = findViewById(R.id.splashPoem);
        poem.setText(POEMS[random.nextInt(POEMS.length)]);
        TextView brand = findViewById(R.id.splashBrand);

        // 图片轻微推近 + 淡入，诗句自下浮出，整体约 1 秒。
        float density = getResources().getDisplayMetrics().density;
        image.setAlpha(0f);
        image.setScaleX(1.08f);
        image.setScaleY(1.08f);
        image.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(900L).setInterpolator(new DecelerateInterpolator(1.6f)).start();

        poem.setAlpha(0f);
        poem.setTranslationY(12f * density);
        poem.animate().alpha(1f).translationY(0f).setStartDelay(180L)
                .setDuration(420L).setInterpolator(new DecelerateInterpolator()).start();

        brand.setAlpha(0f);
        brand.animate().alpha(1f).setStartDelay(320L).setDuration(360L).start();

        if (PrivacyPolicy.isAgreed(this)) {
            beginStartupAfterConsent();
        } else {
            consentDialog = PrivacyPolicy.buildConsentDialog(this, this::beginStartupAfterConsent);
        }
    }

    private android.app.Dialog consentDialog;
    private boolean startedNetworkPreload = false;

    private void beginStartupAfterConsent() {
        if (consentDialog != null) {
            consentDialog.dismiss();
            consentDialog = null;
        }
        DiagLog.init(getApplicationContext());
        if (startedNetworkPreload || isFinishing()) return;
        startedNetworkPreload = true;
        preload();
        handler.postDelayed(goHome, HOLD_MS);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 7001 && resultCode == RESULT_OK && PrivacyPolicy.isAgreed(this)) {
            beginStartupAfterConsent();
        }
    }

    /** 开屏期间顺手预热：本地流代理、B 站指纹、热歌榜缓存。失败静默。 */
    private void preload() {
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            try {
                LocalStreamProxy.get().start();
            } catch (Throwable ignored) {
            }
            try {
                BiliCookieStore.cookieHeader(app);
            } catch (Throwable ignored) {
            }
            try {
                ChartService.hotSongs();
            } catch (Throwable ignored) {
            }
            try {
                NewYearTracks.warmUpAsync(app);
            } catch (Throwable ignored) {
            }
        }, "vkeys-splash-preload").start();
    }

    private void openHome() {
        if (navigated || isFinishing() || isDestroyed()) return;
        navigated = true;
        startActivity(new Intent(this, MainActivity.class));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        finish();
    }

    @Override
    public void onBackPressed() {
        // 开屏不响应返回，避免停在空白页。
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(goHome);
        super.onDestroy();
    }
}
