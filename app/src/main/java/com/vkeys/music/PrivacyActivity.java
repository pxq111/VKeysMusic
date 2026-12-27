package com.vkeys.music;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

/** 隐私政策全文查看与撤回同意页（关于/我的入口，或首次启动弹窗「查看全文」打开）。 */
public class PrivacyActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_privacy);

        findViewById(R.id.privacyBack).setOnClickListener(v -> finish());
        ((TextView) findViewById(R.id.privacyBody)).setText(PrivacyPolicy.FULL_TEXT);

        TextView status = findViewById(R.id.privacyStatus);
        TextView action = findViewById(R.id.privacyAction);

        status.setText("VKeys 音乐 · 个人信息保护说明\n我们坚持本地存储优先，不上传你的歌单、收藏与账号 Cookie。");
        if (PrivacyPolicy.isAgreed(this)) {
            action.setVisibility(android.view.View.GONE);
        } else {
            action.setVisibility(android.view.View.VISIBLE);
            action.setText("我已阅读并同意");
            action.setOnClickListener(v -> {
                PrivacyPolicy.agree(this);
                setResult(RESULT_OK);
                finish();
            });
        }
    }
}
