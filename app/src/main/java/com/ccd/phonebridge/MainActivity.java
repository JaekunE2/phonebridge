package com.ccd.phonebridge;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.List;

public class MainActivity extends Activity {

    private static final int REQ_PROJECTION = 1001;

    private TextView status;
    private TextView endpoint;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        buildUi();
        refresh();
    }

    @Override
    protected void onResume() { super.onResume(); refresh(); }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    private void buildUi() {
        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(24));
        sv.addView(root);

        TextView title = new TextView(this);
        title.setText(getString(R.string.app_name));
        title.setTextSize(24);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("에이전트가 허브를 통해 이 폰을 보고 조작합니다 (ADB 불필요).");
        sub.setTextSize(13);
        sub.setPadding(0, dp(4), 0, dp(16));
        root.addView(sub);

        status = new TextView(this);
        status.setTextSize(14);
        status.setPadding(dp(14), dp(14), dp(14), dp(14));
        status.setBackgroundColor(Color.parseColor("#F0F3F7"));
        root.addView(status);

        endpoint = new TextView(this);
        endpoint.setTextSize(13);
        endpoint.setPadding(dp(14), dp(12), dp(14), dp(12));
        endpoint.setTextIsSelectable(true);
        LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ep.topMargin = dp(10);
        endpoint.setLayoutParams(ep);
        endpoint.setBackgroundColor(Color.parseColor("#0D1B2A"));
        endpoint.setTextColor(Color.parseColor("#9CF5FF"));
        root.addView(endpoint);

        root.addView(button("① 접근성 켜기 (설정 열기)", v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));

        root.addView(button("② 화면 공유 + 세션 시작", v -> requestProjection()));

        root.addView(button("제어만 시작 (화면 공유 없이)", v -> startSession(null, 0)));

        root.addView(button("세션 중지", v -> {
            Intent i = new Intent(this, AgentService.class);
            i.setAction(AgentService.ACTION_STOP);
            startService(i);
            new android.os.Handler().postDelayed(this::refresh, 300);
        }));

        root.addView(button("토큰 복사", v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("token", Prefs.token(this)));
            toast("토큰 복사됨");
        }));

        root.addView(button("토큰 재발급", v -> {
            Prefs.regenToken(this);
            toast("새 토큰 발급 — 세션을 다시 시작하세요");
            refresh();
        }));

        setContentView(sv);
    }

    private Button button(String label, View.OnClickListener l) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setAllCaps(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        btn.setLayoutParams(lp);
        btn.setOnClickListener(l);
        return btn;
    }

    private void requestProjection() {
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PROJECTION && res == Activity.RESULT_OK && data != null) {
            startSession(data, res);
        } else if (req == REQ_PROJECTION) {
            toast("화면 공유 취소됨");
        }
    }

    private void startSession(Intent projectionData, int resultCode) {
        Intent i = new Intent(this, AgentService.class);
        if (projectionData != null) {
            i.putExtra(AgentService.EXTRA_RESULT_CODE, resultCode);
            i.putExtra(AgentService.EXTRA_DATA, projectionData);
        }
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
        new android.os.Handler().postDelayed(this::refresh, 400);
    }

    private void refresh() {
        boolean acc = ControlService.isReady();
        boolean running = AgentService.isRunning();
        boolean sharing = AgentService.isSharing();
        String ip = localIp();
        int port = Prefs.port(this);

        StringBuilder sb = new StringBuilder();
        sb.append("접근성 서비스: ").append(acc ? "✓ 켜짐" : "✗ 꺼짐 (①번 눌러 켜기)").append('\n');
        sb.append("세션: ").append(running ? "✓ 실행 중" : "✗ 중지").append('\n');
        sb.append("화면 공유: ").append(sharing ? "✓ 공유 중" : "– 없음");
        status.setText(sb.toString());

        endpoint.setText("주소:  http://" + (ip == null ? "<폰IP>" : ip) + ":" + port
                + "\n토큰:  " + Prefs.token(this)
                + "\n\n허브 등록: 이 주소+토큰을 관제 안드로이드 기기로 추가");
    }

    private String localIp() {
        try {
            List<NetworkInterface> ifs = Collections.list(NetworkInterface.getNetworkInterfaces());
            for (NetworkInterface nif : ifs) {
                if (!nif.isUp() || nif.isLoopback()) continue;
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (addr.isLoopbackAddress()) continue;
                    String h = addr.getHostAddress();
                    if (h != null && h.indexOf(':') < 0) return h; // IPv4 only
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private void toast(String m) { Toast.makeText(this, m, Toast.LENGTH_SHORT).show(); }
}
