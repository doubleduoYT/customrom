package com.doubleduo.overusecontroller;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public class MainActivity extends Activity {
    private static final long REFRESH_MS = 1000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView statusView;
    private Button overlayButton;
    private boolean askedOverlayThisSession;

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            renderStatus();
            handler.postDelayed(this, REFRESH_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        OveruseService.start(this);

        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText(getString(R.string.app_name) + " v" + BuildConfig.VERSION_NAME);
        title.setTextSize(20f);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        statusView = new TextView(this);
        statusView.setTextSize(16f);
        statusView.setPadding(0, pad, 0, pad);
        root.addView(statusView);

        TextView rules = new TextView(this);
        rules.setTextSize(14f);
        rules.setText("규칙\n"
                + "• 화면 켠 시간 " + minutes(OveruseService.GRACE_MS) + "분 뒤 1단계\n"
                + "• 이후 " + minutes(OveruseService.STAGE_UP_INTERVAL_MS) + "분마다 단계 상승 (최대 "
                + OveruseService.MAX_STAGE + "단계)\n"
                + "• 화면을 끄면 " + minutes(OveruseService.RECOVERY_INTERVAL_MS) + "분마다 단계 하락\n"
                + "• 통화 중에는 일시정지");
        root.addView(rules);

        overlayButton = addButton(root, "오버레이 권한 설정 열기", new Runnable() {
            @Override public void run() { openOverlaySettings(); }
        });

        if (BuildConfig.DEBUG) {
            TextView debug = new TextView(this);
            debug.setText("\n디버그 빌드 전용 테스트 버튼");
            root.addView(debug);
            addStageButton(root, "Test stage 1", 1);
            addStageButton(root, "Test stage 3", 3);
            addStageButton(root, "Test stage 5", 5);
            addStageButton(root, "Reset stage 0", 0);
        }

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // A priv-app can grant its own overlay app-op; only fall back to the
        // settings screen (once per launch) if that did not work.
        if (!SystemTweaks.grantOwnOverlayPermission(this) && !askedOverlayThisSession) {
            askedOverlayThisSession = true;
            openOverlaySettings();
        }
        handler.post(refresh);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    private void openOverlaySettings() {
        if (Build.VERSION.SDK_INT < 23) return;
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable ignored) {}
    }

    private void renderStatus() {
        OveruseService.Status s = OveruseService.getStatus();
        boolean overlayOk = SystemTweaks.canDrawOverlays(this);
        boolean secureOk = SystemTweaks.hasPermission(this, Manifest.permission.WRITE_SECURE_SETTINGS);
        boolean animOk = SystemTweaks.hasPermission(this, "android.permission.SET_ANIMATION_SCALE");
        overlayButton.setVisibility(overlayOk ? Button.GONE : Button.VISIBLE);

        StringBuilder b = new StringBuilder();
        if (!s.running) {
            b.append("서비스 시작 중...\n");
        } else {
            b.append("현재 단계: ").append(s.stage).append(" / ").append(OveruseService.MAX_STAGE).append('\n');
            if (s.inCall) {
                b.append("통화 중이라 일시정지됨\n");
            } else if (s.stage < OveruseService.MAX_STAGE) {
                long target = s.stage == 0 ? OveruseService.GRACE_MS : s.nextStageUpAtMs;
                long left = Math.max(0L, target - s.screenOnAccumMs);
                b.append("다음 단계까지: ").append(formatDuration(left)).append('\n');
            } else {
                b.append("최대 단계\n");
            }
            b.append("누적 사용 시간: ").append(formatDuration(s.screenOnAccumMs)).append('\n');
        }
        b.append('\n');
        b.append("오버레이 권한: ").append(overlayOk ? "허용됨" : "필요함").append('\n');
        b.append("애니메이션 제어: ").append(secureOk || animOk ? "가능" : "불가 (priv-app으로 설치 필요)");
        statusView.setText(b);
    }

    private Button addButton(LinearLayout root, String label, final Runnable action) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setOnClickListener(v -> action.run());
        root.addView(btn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return btn;
    }

    private void addStageButton(LinearLayout root, String label, final int stage) {
        addButton(root, label, () -> OveruseService.setStageForTest(this, stage));
    }

    private static long minutes(long ms) {
        return ms / 60000L;
    }

    private static String formatDuration(long ms) {
        long totalSec = ms / 1000L;
        return (totalSec / 60L) + "분 " + (totalSec % 60L) + "초";
    }
}
