package local.bedframe.remote;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.text.TextUtils;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.location.LocationManager;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;
import local.bedframe.remote.Protocol.Command;
import static local.bedframe.remote.Protocol.Command.*;

public final class MainActivity extends Activity implements BedBleClient.Listener {
    private static final int BG = 0xff0e151b, PANEL = 0xff1d2832, INK = 0xffe2ebef,
            MUTED = 0xffa2b4c1, MINT = 0xff8ddccc, BLUE = 0xffacc6f3, GOLD = 0xfff2c995;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT, FULL = ViewGroup.LayoutParams.MATCH_PARENT;
    private final List<View> controls = new ArrayList<>();
    private final Deque<String> traffic = new ArrayDeque<>();
    private final SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private BedBleClient client;
    private BedBleClient.State state;
    private TextView link, connect, head, leg, mode, snore, voice, source, audio, log;
    private View dot, held;
    private boolean active, multitouch;
    private Toast toast;
    private AlertDialog picker;
    private TextView scanHint;
    private ArrayAdapter<Candidates.Entry> options;
    private boolean chooseAfterGrant, granted;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        client = new BedBleClient(this, this);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = box(true);
        body.setPadding(dp(18), dp(14), dp(18), dp(26));
        scroll.addView(body, FULL, WRAP);
        header(body);
        telemetry(body);
        section(body, "位置调节", "松手停止连发，注意防夹");
        LinearLayout up = row(body, 0);
        direction(up, HEAD_UP, "头部升", true, true);
        direction(up, LEG_UP, "腿部升", false, true);
        LinearLayout down = row(body, 10);
        direction(down, HEAD_DOWN, "头部降", true, false);
        direction(down, LEG_DOWN, "腿部降", false, false);
        shortcuts(body);
        section(body, "预设模式", "轻点启动");
        LinearLayout top = row(body, 0);
        tile(top, ZERO_G, "零重力", R.drawable.ic_zero);
        tile(top, MOVIE, "观影", R.drawable.ic_movie);
        tile(top, SLEEP, "哄睡", R.drawable.ic_moon);
        tile(top, SNORE, "止鼾", R.drawable.ic_snore);
        LinearLayout bottom = row(body, 9);
        tile(bottom, CIRCULATION, "血液循环", R.drawable.ic_pulse);
        tile(bottom, YOGA, "瑜伽", R.drawable.ic_yoga);
        tile(bottom, MATERNITY, "孕妈", R.drawable.ic_mother);
        tile(bottom, ASSIST, "助起", R.drawable.ic_assist);
        audio = section(body, "语音盒", "等待状态");
        LinearLayout songs = row(body, 0);
        small(songs, PREV, "上一首", 0);
        small(songs, PLAY, "播放 / 暂停", 0);
        small(songs, NEXT, "下一首", 0);
        LinearLayout volume = row(body, 9);
        small(volume, QUIETER, "音量 −", 0);
        small(volume, SOURCE, "切音源", 0);
        small(volume, LOUDER, "音量 +", 0);
        section(body, "通信记录", "最近 15 条");
        log = label("暂无收发记录", 12, MUTED);
        log.setTypeface(Typeface.MONOSPACE);
        log.setGravity(Gravity.START);
        log.setPadding(dp(14), dp(12), dp(14), dp(12));
        log.setBackground(shape(0xff141f27, 14));
        log.setLineSpacing(dp(3), 1);
        log.setMaxLines(15);
        add(body, log, FULL, WRAP, 0, 0);
        TextView help = label("松手只停止连发，床体可能继续移动。\n每次按住最多 15 秒，操作时请留意床下安全。", 12, MUTED);
        help.setLineSpacing(dp(3), 1);
        add(body, help, FULL, WRAP, 0, 18);
        setContentView(scroll);
        connection(BedBleClient.State.OFF, 0);
    }

    private void header(LinearLayout parent) {
        LinearLayout row = row(parent, 0);
        LinearLayout title = box(true);
        add(row, title, 0, WRAP, 0, 0);
        TextView name = label("智能床架", 23, INK);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        add(title, name, WRAP, WRAP, 0, 0);
        LinearLayout status = row(title, 4);
        dot = new View(this);
        add(status, dot, 7, 7, 0, 0);
        link = label("", 12, MUTED);
        link.setSingleLine();
        link.setEllipsize(TextUtils.TruncateAt.END);
        link.setGravity(Gravity.START);
        add(status, link, 0, WRAP, 7, 0);
        title.setOnClickListener(v -> startScan(true));
        title.setOnLongClickListener(v -> { startScan(true); return true; });
        title.setContentDescription("扫描或切换床架");
        TextView query = label("查询", 15, INK);
        icon(query, R.drawable.ic_refresh, 17, MUTED, false);
        action(query, QUERY, PANEL);
        add(row, query, 78, 46, 4, 0);
        connect = label("连接", 16, BG);
        connect.setTypeface(Typeface.DEFAULT_BOLD);
        icon(connect, R.drawable.ic_bluetooth, 19, BG, false);
        connect.setOnClickListener(v -> toggle());
        add(row, connect, 88, 46, 9, 0);
    }

    private void telemetry(LinearLayout parent) {
        LinearLayout card = box(true);
        GradientDrawable background = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff203b41, 0xff182830});
        background.setCornerRadius(dp(22));
        background.setStroke(1, 0xff354e55);
        card.setBackground(background);
        card.setPadding(dp(12), dp(8), dp(12), dp(13));
        add(parent, card, FULL, WRAP, 0, 16);
        LinearLayout readings = row(card, 0);
        head = reading(readings, "头部位置", MINT);
        ImageView bed = new ImageView(this);
        bed.setImageResource(R.drawable.position);
        add(readings, bed, 146, 104, 0, 0);
        leg = reading(readings, "腿部位置", BLUE);
        LinearLayout badges = row(card, 6);
        mode = badge(badges);
        snore = badge(badges);
        voice = badge(badges);
        source = badge(badges);
    }

    private TextView reading(LinearLayout parent, String caption, int color) {
        LinearLayout col = box(true);
        add(parent, col, 0, WRAP, 0, 0);
        add(col, label(caption, 14, INK), FULL, WRAP, 0, 0);
        TextView value = label("—", 31, color);
        value.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        value.setSingleLine();
        value.setAutoSizeTextTypeUniformWithConfiguration(16, 31, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        add(col, value, FULL, 42, 0, 3);
        return value;
    }

    private TextView badge(LinearLayout row) {
        TextView badge = label("", 12, MUTED);
        badge.setPadding(dp(6), dp(6), dp(6), dp(6));
        badge.setBackground(shape(0x50071118, 10));
        add(row, badge, 0, WRAP, row.getChildCount() == 0 ? 0 : 5, 0);
        return badge;
    }

    private void direction(LinearLayout row, Command cmd, String caption, boolean isHead, boolean up) {
        int color = isHead ? MINT : BLUE;
        LinearLayout button = box(false);
        button.setGravity(Gravity.CENTER);
        button.setBackground(surface(isHead ? 0xff1c3839 : 0xff223145, 18));
        TextView arrow = label("", 1, color);
        arrow.setBackground(shape(isHead ? 0xff2b514e : 0xff344969, 20));
        icon(arrow, up ? R.drawable.ic_up : R.drawable.ic_down, 24, color, false);
        arrow.setPadding(dp(7), 0, 0, 0);
        add(button, arrow, 38, 38, 0, 0);
        add(button, label(caption, 19, INK), WRAP, WRAP, 11, 0);
        button.setContentDescription(caption);
        // Accessibility click is a single pulse. Normal touch is consumed from down to up.
        button.setOnClickListener(v -> { if (canSend() && client.send(cmd)) client.release(); });
        button.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (canSend() && held == null && client.send(cmd)) {
                        held = v;
                        v.setPressed(true);
                    }
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (e.getX() >= 0 && e.getX() < v.getWidth() && e.getY() >= 0 && e.getY() < v.getHeight()) break;
                    // Sliding off never re-arms until another ACTION_DOWN.
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_UP:
                    if (held == v) release();
                    break;
            }
            return true;
        });
        controls.add(button);
        add(row, button, 0, 76, isHead ? 0 : 10, 0);
    }

    private void shortcuts(LinearLayout body) {
        LinearLayout flat = row(body, 14);
        flat.setPadding(dp(18), 0, dp(16), 0);
        TextView title = label("一键躺平", 18, GOLD);
        icon(title, R.drawable.ic_flat, 23, GOLD, false);
        add(flat, title, WRAP, 66, 0, 0);
        TextView warning = label("检查床下无人和宠物，非急停", 13, 0xffd6bfa2);
        warning.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        add(flat, warning, 0, WRAP, 8, 0);
        action(flat, FLAT, 0xff382f27);
        LinearLayout switches = row(body, 10);
        small(switches, LIGHT, "氛围灯", R.drawable.ic_light);
        small(switches, VOICE, "语音提示", R.drawable.ic_voice);
        small(switches, AUTO_SNORE, "自动止鼾", R.drawable.ic_auto_snore);
    }

    private void tile(LinearLayout row, Command cmd, String text, int id) {
        TextView button = label(text, 14, INK);
        icon(button, id, 24, BLUE, true);
        button.setPadding(0, dp(12), 0, dp(12));
        action(button, cmd, PANEL);
        add(row, button, 0, 74, row.getChildCount() == 0 ? 0 : 9, 0);
    }

    private void small(LinearLayout row, Command cmd, String text, int id) {
        TextView button = label(text, 14, INK);
        if (id != 0) icon(button, id, 19, MINT, false);
        action(button, cmd, PANEL);
        add(row, button, 0, 54, row.getChildCount() == 0 ? 0 : 9, 0);
    }

    private void action(View view, Command cmd, int color) {
        view.setBackground(surface(color, 15));
        controls.add(view);
        view.setOnClickListener(v -> { if (canSend()) client.send(cmd); });
    }

    private boolean canSend() {
        return active && hasWindowFocus() && !multitouch && state == BedBleClient.State.READY;
    }

    private TextView section(LinearLayout body, String title, String note) {
        LinearLayout row = row(body, 21);
        row.setPadding(0, 0, 0, dp(11));
        TextView name = label(title, 18, INK);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setGravity(Gravity.START);
        add(row, name, 0, WRAP, 0, 0);
        TextView hint = label(note, 13, MUTED);
        add(row, hint, WRAP, WRAP, 0, 0);
        return hint;
    }

    private void toggle() {
        if (!active || !hasWindowFocus()) return;
        if (state != BedBleClient.State.OFF) { client.disconnect(); return; }
        startScan(false);
    }

    private void startScan(boolean choose) {
        if (!active || !hasWindowFocus() || held != null || multitouch) return;
        if (state != BedBleClient.State.OFF) client.disconnect();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            chooseAfterGrant = choose;
            requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION}, 1);
            return;
        }
        if (!getSystemService(LocationManager.class).isLocationEnabled()) {
            notice("请先开启系统定位，以便扫描蓝牙设备");
            return;
        }
        client.connect(choose);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != 1) return;
        granted = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        if (granted) resumeScan();
        else notice("扫描蓝牙需要精确定位权限");
    }

    private void resumeScan() {
        if (!granted || !active || !hasWindowFocus()) return;
        granted = false;
        startScan(chooseAfterGrant);
    }

    private void showPicker() {
        LinearLayout body = box(true);
        body.setBackgroundColor(BG);
        body.setPadding(dp(16), dp(18), dp(16), dp(6));
        add(body, label("选择床架", 20, INK), FULL, WRAP, 0, 0);
        scanHint = label("", 13, MUTED);
        add(body, scanHint, FULL, WRAP, 0, 8);
        ListView list = new ListView(this);
        options = new ArrayAdapter<Candidates.Entry>(this, android.R.layout.simple_list_item_1) {
            @Override public View getView(int index, View recycled, ViewGroup parent) {
                Candidates.Entry item = getItem(index);
                TextView row = label((item.advertised ? "FFF1  ·  " : "") + item.label()
                        + "\n" + item.address + "    " + item.rssi + " dBm", 14, item.advertised ? MINT : INK);
                row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(10), dp(12), dp(10));
                row.setBackground(surface(PANEL, 12));
                row.setLineSpacing(dp(4), 1);
                // Bind the address to this row, even if signal changes reorder the list.
                row.setOnClickListener(v -> client.select(item));
                return row;
            }
        };
        options.setNotifyOnChange(false);
        list.setAdapter(options);
        list.setDividerHeight(dp(5));
        add(body, list, FULL, 320, 0, 14);
        picker = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setView(body)
                .setNegativeButton("取消", (d, w) -> client.disconnect())
                .setPositiveButton("重新扫描", (d, w) -> {
                    client.disconnect();
                    client.connect(true);
                })
                .setOnCancelListener(d -> client.disconnect()).show();
    }

    @Override public void devices(List<Candidates.Entry> rows, boolean finished) {
        if (picker == null) showPicker();
        scanHint.setText((finished ? "扫描结束" : "正在扫描") + "  ·  " + rows.size()
                + " 台\n仅选择自己的设备，连接后验证 FFF1");
        options.setNotifyOnChange(false);
        options.clear();
        options.addAll(rows);
        options.notifyDataSetChanged();
    }

    @Override public void connection(BedBleClient.State next, int rssi) {
        state = next;
        if (next != BedBleClient.State.PICKING && picker != null) {
            picker.dismiss();
            picker = null;
            options = null;
            scanHint = null;
        }
        boolean off = next == BedBleClient.State.OFF;
        boolean ready = next == BedBleClient.State.READY;
        for (View v : controls) {
            v.setEnabled(ready);
            v.setAlpha(ready ? 1 : 0.78f);
        }
        dot.setBackground(shape(off ? MUTED : ready ? MINT : GOLD, 4));
        String name = client.savedName();
        link.setText(off ? (name.isEmpty() ? "未连接  ·  扫描设备 ›" : "换设备 ›  " + name) :
                next == BedBleClient.State.SCANNING || next == BedBleClient.State.PICKING ? "扫描中" :
                ready ? "换设备 ›  " + name + "  ·  " + rssi + " dBm" : "连接中  ·  " + rssi + " dBm");
        link.setTextColor(off || ready ? MINT : MUTED);
        connect.setText(off ? "连接" : "断开");
        connect.getCompoundDrawables()[0].setTint(off ? BG : INK);
        connect.setTextColor(off ? BG : INK);
        connect.setBackground(surface(off ? MINT : PANEL, 16));
        if (off) {
            head.setText("—");
            leg.setText("—");
            badgeText(mode, "模式 —", false);
            badgeText(snore, "自动止鼾 —", false);
            badgeText(voice, "语音 —", false);
            badgeText(source, "音源 —", false);
            audio.setText("等待状态");
        }
    }

    private void badgeText(TextView badge, String title, boolean on) {
        badge.setText(title);
        badge.setTextColor(on ? MINT : MUTED);
    }

    @Override public void status(Protocol.Status s) {
        List<String> modes = new ArrayList<>();
        if (s.lyingFlat) modes.add("躺平中");
        if (s.zeroG) modes.add("零重力");
        if (s.movie) modes.add("观影");
        if (s.sleep) modes.add("哄睡");
        if (s.snore) modes.add("止鼾");
        if (s.circulation) modes.add("血液循环");
        if (s.yoga) modes.add("瑜伽");
        if (s.maternity) modes.add("孕妈");
        if (s.assist) modes.add("助起");
        badgeText(mode, modes.isEmpty() ? "无预设" : String.join(" · ", modes), !modes.isEmpty());
        badgeText(snore, "自动止鼾 " + (s.autoSnore ? "开" : "关"), s.autoSnore);
        badgeText(voice, "语音 " + (s.voice ? "开" : "关"), s.voice);
        String input = s.bluetoothMusic ? "蓝牙" : "TF";
        badgeText(source, input + " · 音量 " + s.volume, s.playing);
        audio.setText(input + "  ·  " + (s.playing ? "播放中" : "已暂停") + "  ·  音量 " + s.volume);
    }

    @Override public void position(Protocol.Position p) {
        head.setText(Integer.toString(p.headRaw));
        leg.setText(Integer.toString(p.legRaw));
    }

    @Override public void log(String line) {
        if (traffic.size() == 15) traffic.removeLast();
        traffic.addFirst(clock.format(new Date()) + "  " + line);
        log.setText(String.join("\n", traffic));
    }

    @Override public void notice(String message) {
        if (toast != null) toast.cancel();
        toast = Toast.makeText(this, message, Toast.LENGTH_SHORT);
        toast.show();
    }

    @Override public void holdEnded() {
        if (held != null) held.setPressed(false);
        held = null;
    }

    private void release() {
        client.release();
        holdEnded();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) multitouch = false;
        if (!multitouch && event.getPointerCount() > 1) {
            multitouch = true;
            release();
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
        }
        return multitouch || super.dispatchTouchEvent(event);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        if (!focused && client != null) release();
        super.onWindowFocusChanged(focused);
        if (focused) resumeScan();
    }
    @Override protected void onResume() { super.onResume(); active = true; resumeScan(); }
    @Override protected void onPause() { active = false; release(); super.onPause(); }
    @Override protected void onStop() { client.disconnect(); super.onStop(); }

    private int dp(int value) {
        return value < 0 ? value : Math.round(value * getResources().getDisplayMetrics().density);
    }

    private LinearLayout box(boolean vertical) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        return box;
    }

    private LinearLayout row(LinearLayout parent, int top) {
        LinearLayout row = box(false);
        add(parent, row, FULL, WRAP, 0, top);
        return row;
    }

    private void add(LinearLayout parent, View child, int width, int height, int left, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(width), dp(height), width == 0 ? 1 : 0);
        p.setMargins(dp(left), dp(top), 0, 0);
        parent.addView(child, p);
    }

    private TextView label(String text, int sp, int color) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(sp);
        v.setIncludeFontPadding(false);
        v.setTextColor(color);
        v.setGravity(Gravity.CENTER);
        return v;
    }

    private void icon(TextView view, int id, int size, int color, boolean above) {
        Drawable d = getDrawable(id).mutate();
        d.setTint(color);
        d.setBounds(0, 0, dp(size), dp(size));
        view.setCompoundDrawablePadding(dp(above ? 6 : 5));
        view.setCompoundDrawables(above ? null : d, above ? d : null, null, null);
        if (!above && view.getText().length() > 0) {
            // TextView pins a start drawable to the padding edge. Center icon and text as a group.
            view.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            view.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                int space = v.getWidth() - dp(size + 5) - (int)Math.ceil(view.getPaint().measureText(view.getText().toString()));
                v.setPadding(Math.max(0, space / 2), 0, 0, 0);
            });
        }
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(radius));
        d.setColor(color);
        return d;
    }

    private Drawable surface(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x408edcca), shape(color, radius), null);
    }
}
