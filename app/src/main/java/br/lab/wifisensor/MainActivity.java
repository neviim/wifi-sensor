package br.lab.wifisensor;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity implements SensorEngine.Listener {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private SensorEngine eng;
    private LinearLayout root;
    private FrameLayout stage;

    // paisagem: modo de monitoramento em tela cheia
    private boolean isLand;
    private LinearLayout land, landInfo;
    private OrbView orbL;
    private DotChart dotsL;
    private TextView tvLClock, tvLStatus, tvLRoom, tvLRssi, tvLVar, tvLDev, tvLEvent;
    private long lastShift;
    private TextView tvLLabel, tvLHa;

    // Home Assistant (radar LD2450 / sensor de presença)
    private HaClient ha;
    private TextView tvHa, tvHaStatus;
    private final TextView[] haValues = new TextView[4];

    // MQTT: o celular como dispositivo no Home Assistant
    private MqttPublisher mqtt;
    private TextView tvMqStatus;
    private final TextView[] mqValues = new TextView[3];
    private final android.graphics.Bitmap[] textures = new android.graphics.Bitmap[2];
    private final View[] screens = new View[5];
    private NavBar nav;
    private int tab = 0;

    // monitor
    private OrbView orb;
    private EyeButton eye;
    private final List<View> infoViews = new ArrayList<>();
    private DialView dial;
    private DotChart dots;
    private TextView tvLive, tvFreq, tvRssiPill, tvStatusPill, tvRoom, tvCompat, tvSentence, tvLastEvent;
    private LinearLayout monitorRooms;
    private final List<TextView> monitorRoomTexts = new ArrayList<>();
    private final List<GradientDrawable> monitorRoomDots = new ArrayList<>();
    private final List<String> monitorRoomNames = new ArrayList<>();

    // cômodos
    private LinearLayout roomsContainer, calCard;
    private TextView tvCalMsg, tvCalResult;
    private ProgressBar calBar;
    private final List<TextView> roomCompatTexts = new ArrayList<>();
    private final List<String> roomCompatNames = new ArrayList<>();

    // gráficos
    private GraphView gRssi, gScore;

    // histórico
    private LinearLayout eventsContainer;
    private TextView tileCount, tileLast, tileTotal;

    // ajustes
    private TextView tvSensValue, tvDiag;

    private final SimpleDateFormat hhmmss = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
    private final SimpleDateFormat hhmm = new SimpleDateFormat("HH:mm", Locale.getDefault());
    private final SimpleDateFormat ddmm = new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.init(this);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(0xFF07090C);
        eng = new SensorEngine(this);
        eng.setListener(this);
        ha = new HaClient(this);
        String ver = "?";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignored) { }
        mqtt = new MqttPublisher(this, ver);
        applyHaExtras(getIntent());
        applyKeepScreen();

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        FrameLayout content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(MATCH, 0, 1));
        screens[0] = buildMonitor();
        screens[1] = buildRooms();
        screens[2] = buildGraphs();
        screens[3] = buildHistory();
        screens[4] = buildSettings();
        for (View s : screens) content.addView(s, new FrameLayout.LayoutParams(MATCH, MATCH));
        nav = new NavBar(this);
        nav.setOnSelect(this::showTab);
        nav.setLayerType(View.LAYER_TYPE_HARDWARE, null);   // estática: composta como textura
        root.addView(nav, new LinearLayout.LayoutParams(MATCH, WRAP));
        stage = new FrameLayout(this);
        stage.addView(root, new FrameLayout.LayoutParams(MATCH, MATCH));
        land = buildAmbient();
        stage.addView(land, new FrameLayout.LayoutParams(MATCH, MATCH));
        applyBackground();
        setContentView(stage);
        showTab(0);
        applyOrientation(getResources().getConfiguration().orientation);

        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, 1);
        }
        onRoomsChanged();
        rebuildEvents();
        eng.start();
        ha.start();
        mqtt.start();
        // automação: am start ... --ez pinShortcut true pede o atalho na tela inicial
        if (getIntent().getBooleanExtra("pinShortcut", false)) pinShortcut();
        applyRenameExtra(getIntent());
    }

    @Override
    protected void onDestroy() {
        eng.stop();
        ha.stop();
        mqtt.stop();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (tab != 0) { nav.select(0); showTab(0); } else super.onBackPressed();
    }

    private void showTab(int i) {
        tab = i;
        for (int k = 0; k < screens.length; k++) screens[k].setVisibility(k == i ? View.VISIBLE : View.GONE);
        if (i == 3) rebuildEvents();
        if (i == 4) updateDiag();
    }

    /** Textura de fundo escolhida em Ajustes, com véu escuro conforme a intensidade. */
    private void applyBackground() {
        int style = eng.bgStyle();
        android.graphics.Bitmap bmp = null;
        if (style < 2) {
            if (textures[style] == null) {
                textures[style] = android.graphics.BitmapFactory.decodeResource(getResources(),
                        style == 0 ? R.drawable.bg_rock : R.drawable.bg_mesh);
            }
            bmp = textures[style];
        }
        int[] veils = {0xC4, 0x9C, 0x6A};
        int veil = veils[Math.max(0, Math.min(2, eng.bgIntensity()))];
        if (isLand) veil = Math.min(0xE0, veil + 0x26);   // paisagem amplia a textura: véu mais denso para leitura à distância
        stage.setBackground(new TextureBackground(bmp, veil));
    }

    private void applyKeepScreen() {
        if (eng.keepScreen() || isLand) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    // =================================================================== PAISAGEM (monitoramento)

    private LinearLayout buildAmbient() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setVisibility(View.GONE);

        orbL = new OrbView(this, true);
        l.addView(orbL, new LinearLayout.LayoutParams(0, MATCH, 1.05f));

        landInfo = new LinearLayout(this);
        landInfo.setOrientation(LinearLayout.VERTICAL);
        landInfo.setPadding(Ui.dp(8), Ui.dp(26), Ui.dp(36), Ui.dp(22));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(Ui.caps(this, "Sensor Wi-Fi"), new LinearLayout.LayoutParams(0, WRAP, 1));
        tvLClock = Ui.text(this, "", 20, Ui.TEXT2, Ui.THIN);
        top.addView(tvLClock);
        landInfo.addView(top);

        View spacer = new View(this);
        landInfo.addView(spacer, new LinearLayout.LayoutParams(MATCH, 0, 1));

        tvLLabel = Ui.caps(this, "Ambiente");
        landInfo.addView(tvLLabel);
        tvLStatus = Ui.text(this, "—", 54, Ui.CYAN, Ui.THIN);
        tvLStatus.setLetterSpacing(-0.02f);
        tvLStatus.setSingleLine(true);
        tvLStatus.setPadding(0, Ui.dp(8), 0, Ui.dp(6));
        landInfo.addView(tvLStatus);
        tvLRoom = Ui.text(this, "", 16, Ui.TEXT2, Ui.LIGHT);
        tvLRoom.setSingleLine(true);
        landInfo.addView(tvLRoom);
        tvLHa = Ui.text(this, "", 13, Ui.TEXT3, Ui.REGULAR);
        tvLHa.setSingleLine(true);
        tvLHa.setVisibility(View.GONE);
        landInfo.addView(tvLHa, Ui.lpm(MATCH, WRAP, 0, 6, 0, 0));

        LinearLayout metrics = new LinearLayout(this);
        tvLRssi = metric(metrics, "RSSI · dBm");
        tvLVar = metric(metrics, "Variação · dB");
        tvLDev = metric(metrics, "Desvio");
        landInfo.addView(metrics, Ui.lpm(MATCH, WRAP, 0, 26, 0, 0));

        View spacer2 = new View(this);
        landInfo.addView(spacer2, new LinearLayout.LayoutParams(MATCH, 0, 1));

        dotsL = new DotChart(this);
        landInfo.addView(dotsL, new LinearLayout.LayoutParams(MATCH, WRAP));
        tvLEvent = Ui.text(this, "", 12, Ui.TEXT3, Ui.REGULAR);
        tvLEvent.setSingleLine(true);
        landInfo.addView(tvLEvent, Ui.lpm(MATCH, WRAP, 0, 10, 0, 0));

        l.addView(landInfo, new LinearLayout.LayoutParams(0, MATCH, 1f));
        return l;
    }

    private TextView metric(LinearLayout parent, String label) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        TextView v = Ui.text(this, "—", 30, Ui.TEXT, Ui.THIN);
        v.setSingleLine(true);
        c.addView(v);
        TextView l = Ui.caps(this, label);
        l.setTextSize(10);
        l.setPadding(0, Ui.dp(6), 0, 0);
        c.addView(l);
        v.setTag(l);   // rótulo, para trocar quando o radar estiver ativo
        parent.addView(c, new LinearLayout.LayoutParams(0, WRAP, 1));
        return v;
    }

    private void applyOrientation(int orientation) {
        isLand = orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        root.setVisibility(isLand ? View.GONE : View.VISIBLE);
        land.setVisibility(isLand ? View.VISIBLE : View.GONE);
        applyImmersive();
        applyKeepScreen();
        if (stage != null) applyBackground();
        if (isLand) updateAmbient();
    }

    /** Paisagem: tela cheia imersiva (sem barras do sistema). Retrato: barras normais. */
    @SuppressWarnings("deprecation")
    private void applyImmersive() {
        View decor = getWindow().getDecorView();
        if (isLand) {
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        } else {
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        }
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        applyOrientation(c.orientation);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && isLand) applyImmersive();
    }

    private void feedOrb(OrbView o) {
        float thr = eng.threshold();
        boolean hasRef = eng.ref != null;
        float devNorm = hasRef ? (float) (Math.abs(eng.rssi - eng.base) / eng.meanTol) : (float) (eng.wStd / 1.5);
        float energy = hasRef ? (float) Math.min(eng.score / thr, 1.5) / 1.5f : (float) Math.min(eng.wStd / 2, 1) * 0.5f;
        o.push(devNorm, energy, eng.motion, eng.rssiChanged);
        o.setCalibration(eng.calibrating && eng.calRecording ? eng.calProgress : -1);
    }

    private void updateAmbient() {
        long now = System.currentTimeMillis();
        tvLClock.setText(hhmm.format(new Date(now)));
        boolean hasRef = eng.ref != null;
        dotsL.add((float) eng.rssi, eng.dev, hasRef ? (float) eng.base : Float.NaN);

        int col = eng.motion ? Ui.AMBER : Ui.CYAN;
        if (!eng.connected) {
            setText(tvLStatus, "Sem Wi-Fi", Ui.TEXT2);
            tvLRoom.setText("Conecte o celular a uma rede");
        } else if (eng.calibrating) {
            setText(tvLStatus, "Calibrando", Ui.AMBER);
            tvLRoom.setText(eng.calName + "  ·  " + eng.calLeft + " s");
        } else if (!hasRef) {
            setText(tvLStatus, "Sem calibração", Ui.TEXT2);
            tvLRoom.setText("Calibre um cômodo no modo retrato");
        } else {
            setText(tvLStatus, eng.motion ? "Movimento" : "Estável", col);
            double c = eng.compat(eng.ref);
            tvLRoom.setText(eng.ref.name + (c >= 0 ? String.format(Locale.getDefault(), "  ·  compatível %.0f%%", c) : "")
                    + (eng.motion ? "  ·  há " + (now - eng.motionSince) / 1000 + " s" : ""));
        }
        // radar no Home Assistant: o estado passa a ser a contagem de pessoas; o Wi-Fi vai para a linha do cômodo
        boolean radar = ha.radarEnabled() && ha.ok && ha.count >= 0;
        setText(tvLLabel, radar ? "PESSOAS · RADAR" : "AMBIENTE", Ui.TEXT2);
        if (radar && eng.connected && !eng.calibrating) {
            setText(tvLStatus, ha.count == 0 ? "Ninguém" : pessoas(ha.count),
                    ha.count == 0 ? Ui.TEXT2 : eng.motion ? Ui.AMBER : Ui.GOLD);
            String wifi = !hasRef ? "Wi-Fi sem calibração" : "Wi-Fi " + (eng.motion ? "em movimento" : "estável")
                    + "  ·  " + eng.ref.name;
            tvLRoom.setText(wifi);
        }
        boolean showHa = ha.configured() && (!ha.ok || !ha.presenceEntity().isEmpty());
        tvLHa.setVisibility(showHa ? View.VISIBLE : View.GONE);
        if (showHa) {
            String hs = ha.ok ? presencePart() : haSummary();
            if (!hs.contentEquals(tvLHa.getText())) tvLHa.setText(hs);
            tvLHa.setTextColor(ha.ok && ha.presence == 1 ? Ui.GOLD : Ui.TEXT3);
        }

        tvLRssi.setText(eng.connected ? String.format(Locale.getDefault(), "%.0f", eng.rssi) : "—");
        ((TextView) tvLVar.getTag()).setText(radar ? "MAIS PRÓXIMA · M" : "VARIAÇÃO · DB");
        if (radar) {
            float n = nearestM();
            tvLVar.setText(Float.isNaN(n) ? "—" : String.format(Locale.getDefault(), "%.1f", n));
        } else tvLVar.setText(eng.connected ? String.format(Locale.getDefault(), "±%.1f", eng.wStd) : "—");
        tvLDev.setText(hasRef ? Math.round(eng.score / eng.threshold() * 100) + "%" : "—");
        tvLDev.setTextColor(hasRef && eng.score >= eng.threshold() ? Ui.AMBER : Ui.TEXT);

        if (eng.events.isEmpty()) tvLEvent.setText("Nenhum evento registrado");
        else {
            SensorEngine.Event e = eng.events.get(0);
            tvLEvent.setText("Último evento  " + hhmm.format(new Date(e.start)) + "  ·  " + e.room + "  ·  "
                    + Math.max(1, (e.end - e.start) / 1000) + " s");
        }

        // proteção AMOLED: desloca o bloco de texto alguns pixels a cada minuto
        if (now - lastShift > 60_000) {
            lastShift = now;
            landInfo.animate().translationX((float) ((Math.random() - 0.5) * Ui.dp(10)))
                    .translationY((float) ((Math.random() - 0.5) * Ui.dp(10))).setDuration(2000).start();
        }
    }

    private void setText(TextView t, String s, int color) {
        if (!s.contentEquals(t.getText())) t.setText(s);
        t.setTextColor(color);
    }

    // =================================================================== MONITOR

    private View buildMonitor() {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        sv.addView(col);

        // --- herói: esfera
        FrameLayout hero = new FrameLayout(this);
        orb = new OrbView(this);
        hero.addView(orb, new FrameLayout.LayoutParams(MATCH, MATCH));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(Ui.dp(22), Ui.dp(18), Ui.dp(22), 0);
        TextView title = Ui.text(this, "Sensor Wi-Fi", 24, Ui.TEXT, Ui.LIGHT);
        title.setLetterSpacing(0.02f);
        head.addView(title);
        TextView sub = Ui.text(this, "Movimento pelo sinal do roteador", 13, Ui.TEXT2, Ui.LIGHT);
        sub.setPadding(0, Ui.dp(4), 0, 0);
        head.addView(sub);
        hero.addView(head, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP));

        tvLive = Ui.pill(this, "TEMPO REAL", Ui.ACCENT);
        hero.addView(tvLive, frame(Gravity.TOP | Gravity.END, 0, 76, 16, 0));
        tvFreq = Ui.pill(this, "", Ui.TEXT2);
        hero.addView(tvFreq, frame(Gravity.CENTER_VERTICAL | Gravity.END, 0, 40, 12, 0));
        tvRssiPill = Ui.pill(this, "", Ui.TEXT);
        hero.addView(tvRssiPill, frame(Gravity.BOTTOM | Gravity.START, 16, 0, 0, 78));
        tvStatusPill = Ui.pill(this, "", Ui.ACCENT);
        hero.addView(tvStatusPill, frame(Gravity.BOTTOM | Gravity.END, 0, 0, 16, 4));

        // modo limpo: olho (ou toque no orbe) mostra/oculta os textos informativos
        infoViews.add(sub);
        infoViews.add(tvLive);
        infoViews.add(tvFreq);
        infoViews.add(tvRssiPill);
        infoViews.add(tvStatusPill);
        eye = new EyeButton(this);
        hero.addView(eye, frame(Gravity.TOP | Gravity.END, 0, 20, 16, 0));
        eye.setOnClickListener(v -> toggleInfo());
        orb.setOnClickListener(v -> toggleInfo());
        applyInfo(false);
        col.addView(hero, new LinearLayout.LayoutParams(MATCH, Ui.dp(372)));

        // --- mostrador + cômodo identificado
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.HORIZONTAL);
        mid.setGravity(Gravity.CENTER_VERTICAL);
        mid.setPadding(Ui.dp(18), Ui.dp(10), Ui.dp(20), Ui.dp(10));
        dial = new DialView(this);
        mid.addView(dial, new LinearLayout.LayoutParams(Ui.dp(150), Ui.dp(150)));
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(Ui.dp(18), 0, 0, 0);
        info.addView(Ui.caps(this, "Cômodo identificado"));
        tvRoom = Ui.text(this, "—", 27, Ui.ACCENT, Ui.LIGHT);
        tvRoom.setPadding(0, Ui.dp(8), 0, Ui.dp(6));
        tvRoom.setSingleLine(true);
        info.addView(tvRoom);
        tvCompat = Ui.text(this, "", 12.5f, Ui.TEXT2, Ui.REGULAR);
        info.addView(tvCompat);
        View div = new View(this);
        div.setBackgroundColor(Ui.LINE);
        info.addView(div, Ui.lpm(MATCH, Math.max(1, Ui.dp(0.6f)), 0, 14, 0, 14));
        tvSentence = Ui.text(this, "", 15, Ui.TEXT, Ui.LIGHT);
        tvSentence.setLineSpacing(Ui.dp(3), 1);
        info.addView(tvSentence);
        mid.addView(info, new LinearLayout.LayoutParams(0, WRAP, 1));
        mid.setLayerType(View.LAYER_TYPE_HARDWARE, null);   // só redesenha quando os dados mudam
        col.addView(mid);

        // --- painel inferior curvo
        LinearLayout low = new LinearLayout(this);
        low.setOrientation(LinearLayout.VERTICAL);
        low.setBackground(new ArcPanel(true, 56));
        low.setPadding(Ui.dp(22), Ui.dp(62), Ui.dp(22), Ui.dp(26));
        low.addView(Ui.caps(this, "Sinal · tempo real"));
        dots = new DotChart(this);
        low.addView(dots, Ui.lpm(MATCH, WRAP, 0, 10, 0, 0));
        tvHa = Ui.text(this, "", 13, Ui.TEXT2, Ui.REGULAR);
        tvHa.setSingleLine(true);
        tvHa.setOnClickListener(v -> { nav.select(4); showTab(4); });
        low.addView(tvHa, Ui.lpm(MATCH, WRAP, 0, 14, 0, 0));
        TextView rc = Ui.caps(this, "Cômodos calibrados");
        low.addView(rc, Ui.lpm(WRAP, WRAP, 0, 22, 0, 6));
        monitorRooms = new LinearLayout(this);
        monitorRooms.setOrientation(LinearLayout.VERTICAL);
        low.addView(monitorRooms);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        tvLastEvent = Ui.text(this, "", 12, Ui.TEXT2, Ui.REGULAR);
        tvLastEvent.setSingleLine(true);
        tvLastEvent.setPadding(Ui.dp(14), Ui.dp(11), Ui.dp(14), Ui.dp(11));
        tvLastEvent.setBackground(Ui.round(0x66000000, Ui.LINE, 12));
        row.addView(tvLastEvent, new LinearLayout.LayoutParams(0, WRAP, 1));
        TextView cal = primaryButton("+  Calibrar");
        cal.setOnClickListener(v -> askCalibration(null));
        row.addView(cal, Ui.lpm(WRAP, WRAP, 10, 0, 0, 0));
        low.addView(row, Ui.lpm(MATCH, WRAP, 0, 22, 0, 0));
        low.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        col.addView(low, new LinearLayout.LayoutParams(MATCH, WRAP));
        return sv;
    }

    private void toggleInfo() {
        eng.setShowInfo(!eng.showInfo());
        applyInfo(true);
        orb.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
    }

    private void applyInfo(boolean animate) {
        boolean show = eng.showInfo();
        eye.setOpen(show);
        for (View v : infoViews) {
            float a = show ? 1f : 0f, ty = show ? 0 : -Ui.dp(6);
            if (animate) v.animate().alpha(a).translationY(ty).setDuration(show ? 320 : 240).start();
            else { v.setAlpha(a); v.setTranslationY(ty); }
        }
    }

    private FrameLayout.LayoutParams frame(int gravity, int l, int t, int r, int b) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(WRAP, WRAP, gravity);
        p.setMargins(Ui.dp(l), Ui.dp(t), Ui.dp(r), Ui.dp(b));
        return p;
    }

    private void rebuildMonitorRooms() {
        monitorRooms.removeAllViews();
        monitorRoomTexts.clear();
        monitorRoomDots.clear();
        monitorRoomNames.clear();
        List<RoomStore.Room> rooms = eng.store.all();
        if (rooms.isEmpty()) {
            TextView t = Ui.text(this, "Nenhum cômodo ainda. Toque em Calibrar com o ambiente vazio.", 14, Ui.TEXT3, Ui.LIGHT);
            t.setPadding(0, Ui.dp(6), 0, Ui.dp(6));
            monitorRooms.addView(t);
            return;
        }
        for (RoomStore.Room r : rooms) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Ui.dp(7), 0, Ui.dp(7));
            View dot = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(Ui.ACCENT);
            dot.setBackground(g);
            row.addView(dot, Ui.lpm(Ui.dp(7), Ui.dp(7), 2, 0, 12, 0));
            TextView t = Ui.text(this, r.name, 15, Ui.TEXT, Ui.LIGHT);
            row.addView(t);
            monitorRooms.addView(row);
            monitorRoomTexts.add(t);
            monitorRoomDots.add(g);
            monitorRoomNames.add(r.name);
        }
    }

    private void updateMonitor() {
        float thr = eng.threshold();
        boolean hasRef = eng.ref != null;
        float devNorm = hasRef ? (float) (Math.abs(eng.rssi - eng.base) / eng.meanTol) : (float) (eng.wStd / 1.5);
        float energy = hasRef ? (float) Math.min(eng.score / thr, 1.5) / 1.5f : (float) Math.min(eng.wStd / 2, 1) * 0.5f;
        orb.push(devNorm, energy, eng.motion, eng.rssiChanged);
        orb.setCalibration(eng.calibrating && eng.calRecording ? eng.calProgress : -1);
        dial.set(hasRef ? (float) (eng.score / thr) : 0, eng.motion);
        dots.add((float) eng.rssi, eng.dev, hasRef ? (float) eng.base : Float.NaN);
        String hs = ha.configured() ? haSummary() : "Home Assistant: não configurado  ·  toque para ajustar";
        if (!hs.contentEquals(tvHa.getText())) tvHa.setText(hs);
        tvHa.setTextColor(ha.configured() && ha.ok ? (ha.count > 0 || ha.presence == 1 ? Ui.GOLD : Ui.TEXT2) : Ui.TEXT3);

        if (!eng.connected) {
            setPill(tvStatusPill, "SEM WI-FI", Ui.TEXT2);
            tvSentence.setText("Conecte o celular a uma rede Wi-Fi.");
            return;
        }
        tvRssiPill.setText(String.format(Locale.getDefault(), "%.0f dBm  ·  ±%.1f dB", eng.rssi, eng.wStd));
        if (eng.freq > 0) {
            tvFreq.setVisibility(View.VISIBLE);
            tvFreq.setText(String.format(Locale.getDefault(), "%.1f GHz  ·  canal %d", eng.freq / 1000f, SensorEngine.channel(eng.freq)));
        } else tvFreq.setVisibility(View.GONE);

        if (eng.calibrating) {
            setPill(tvLive, eng.calRecording ? "MEDINDO · " + eng.calLeft + " s" : "PREPARO · " + eng.calLeft + " s", Ui.WARM);
        } else {
            setPill(tvLive, "●  TEMPO REAL", Ui.ACCENT);
        }

        int accent = eng.motion ? Ui.WARM : Ui.ACCENT;
        if (eng.calibrating) {
            setPill(tvStatusPill, "CALIBRANDO " + eng.calName.toUpperCase(), Ui.WARM);
            tvRoom.setText(eng.calName);
            tvRoom.setTextColor(Ui.WARM);
            tvCompat.setText(eng.calRecording ? eng.calCount + " amostras coletadas" : "Saia do cômodo agora");
            tvSentence.setText(eng.calRecording ? "Medindo o ambiente vazio. Não entre no cômodo."
                    : "A medição começa em " + eng.calLeft + " s.");
        } else if (!hasRef) {
            setPill(tvStatusPill, "AGUARDANDO CALIBRAÇÃO", Ui.TEXT2);
            tvRoom.setText("—");
            tvRoom.setTextColor(Ui.TEXT2);
            tvCompat.setText("Nenhuma assinatura salva");
            tvSentence.setText("Calibre um cômodo vazio para começar.");
        } else {
            setPill(tvStatusPill, eng.motion ? "MOVIMENTO DETECTADO" : "AMBIENTE ESTÁVEL", accent);
            tvRoom.setText(eng.ref.name);
            tvRoom.setTextColor(accent);
            double c = eng.compat(eng.ref);
            tvCompat.setText((c >= 0 ? String.format(Locale.getDefault(), "Compatível %.0f%%", c) : "Analisando…")
                    + (eng.isAuto() ? "  ·  auto" : "  ·  fixo"));
            if (eng.motion) {
                long s = (System.currentTimeMillis() - eng.motionSince) / 1000;
                tvSentence.setText("Movimento no ambiente calibrado há " + s + " s.");
            } else {
                tvSentence.setText("Nenhuma perturbação no sinal.");
            }
        }

        for (int i = 0; i < monitorRoomNames.size(); i++) {
            String name = monitorRoomNames.get(i);
            RoomStore.Room r = eng.store.get(name);
            if (r == null) continue;
            boolean active = hasRef && eng.ref.name.equals(name);
            double c = eng.compat(r);
            String state = active ? (eng.motion ? "Movimento" : "Estável") : "Em espera";
            monitorRoomTexts.get(i).setText(name + "  ·  " + state
                    + (c >= 0 ? String.format(Locale.getDefault(), "  (%.0f%%)", c) : ""));
            monitorRoomTexts.get(i).setTextColor(active ? Ui.TEXT : Ui.TEXT2);
            monitorRoomDots.get(i).setColor(active ? accent : Ui.TEXT3);
        }

        if (eng.events.isEmpty()) tvLastEvent.setText("Nenhum evento registrado");
        else {
            SensorEngine.Event e = eng.events.get(0);
            tvLastEvent.setText(hhmmss.format(new Date(e.start)) + "  ·  " + e.room + "  ·  " + (e.end - e.start) / 1000 + " s");
        }
    }

    private void setPill(TextView t, String s, int color) {
        if (!s.contentEquals(t.getText())) t.setText(s);
        Object tag = t.getTag();
        if (tag == null || (int) tag != color) {
            t.setTag(color);
            t.setTextColor(color);
            t.setBackground(Ui.round(0xB30D131A, Ui.alpha(color, 90), 100));
        }
    }

    // =================================================================== CÔMODOS

    private LinearLayout page(ScrollView sv, String title, String subtitle) {
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(20), Ui.dp(8), Ui.dp(20), Ui.dp(32));
        sv.addView(col);
        col.addView(Ui.title(this, title));
        if (subtitle != null) {
            TextView s = Ui.text(this, subtitle, 14, Ui.TEXT2, Ui.LIGHT);
            s.setLineSpacing(Ui.dp(3), 1);
            col.addView(s, Ui.lpm(MATCH, WRAP, 0, 2, 0, 18));
        }
        return col;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.card());
        c.setPadding(Ui.dp(18), Ui.dp(16), Ui.dp(18), Ui.dp(16));
        parent.addView(c, Ui.lpm(MATCH, WRAP, 0, 0, 0, 12));
        return c;
    }

    private TextView primaryButton(String s) {
        TextView t = Ui.text(this, s, 13, Ui.ACCENT, Ui.MEDIUM);
        t.setLetterSpacing(0.04f);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(18), Ui.dp(12), Ui.dp(18), Ui.dp(12));
        t.setBackground(Ui.round(Ui.alpha(Ui.ACCENT, 26), Ui.alpha(Ui.ACCENT, 120), 100));
        return t;
    }

    private TextView quietButton(String s, int color) {
        TextView t = Ui.text(this, s, 13, color, Ui.MEDIUM);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(14), Ui.dp(9), Ui.dp(14), Ui.dp(9));
        t.setBackground(Ui.round(Ui.alpha(color, 18), 0, 100));
        return t;
    }

    private View buildRooms() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = page(sv, "Cômodos",
                "Cada cômodo guarda a assinatura do sinal com o ambiente vazio. Toque num cartão para monitorá-lo.");

        calCard = card(col);
        calCard.addView(Ui.caps(this, "Calibração em andamento"));
        tvCalMsg = Ui.text(this, "", 16, Ui.TEXT, Ui.LIGHT);
        tvCalMsg.setPadding(0, Ui.dp(10), 0, Ui.dp(12));
        calCard.addView(tvCalMsg);
        calBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        calBar.setMax(1000);
        calBar.setProgressTintList(ColorStateList.valueOf(Ui.WARM));
        calBar.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.TEXT3));
        calCard.addView(calBar, new LinearLayout.LayoutParams(MATCH, Ui.dp(6)));
        TextView cancel = quietButton("Cancelar", Ui.TEXT2);
        cancel.setOnClickListener(v -> eng.cancelCalibration());
        LinearLayout.LayoutParams cp = Ui.lpm(WRAP, WRAP, 0, 14, 0, 0);
        cp.gravity = Gravity.END;
        calCard.addView(cancel, cp);
        calCard.setVisibility(View.GONE);

        tvCalResult = Ui.text(this, "", 13, Ui.TEXT2, Ui.REGULAR);
        tvCalResult.setLineSpacing(Ui.dp(3), 1);
        tvCalResult.setVisibility(View.GONE);
        col.addView(tvCalResult, Ui.lpm(MATCH, WRAP, 4, 0, 4, 14));

        roomsContainer = new LinearLayout(this);
        roomsContainer.setOrientation(LinearLayout.VERTICAL);
        col.addView(roomsContainer);

        TextView add = primaryButton("+  Calibrar novo cômodo");
        add.setOnClickListener(v -> askCalibration(null));
        col.addView(add, Ui.lpm(MATCH, WRAP, 0, 8, 0, 18));

        TextView tip = Ui.text(this, "Para identificar o cômodo, cada um precisa ter um nível de sinal diferente. "
                + "Com um único roteador, cômodos à mesma distância dele podem se confundir. "
                + "Recalibre se mudar móveis, o roteador ou a posição do celular.", 13, Ui.TEXT3, Ui.LIGHT);
        tip.setLineSpacing(Ui.dp(3), 1);
        col.addView(tip);
        return sv;
    }

    private void rebuildRooms() {
        roomsContainer.removeAllViews();
        roomCompatTexts.clear();
        roomCompatNames.clear();
        boolean auto = eng.isAuto();

        LinearLayout ac = roomCard(auto);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(Ui.text(this, "Automático", 19, auto ? Ui.ACCENT : Ui.TEXT, Ui.LIGHT), new LinearLayout.LayoutParams(0, WRAP, 1));
        if (auto) top.addView(Ui.caps(this, "Ativo"));
        ac.addView(top);
        TextView ad = Ui.text(this, "Escolhe o cômodo calibrado mais compatível com o sinal dos últimos 30 s.", 13, Ui.TEXT2, Ui.LIGHT);
        ad.setPadding(0, Ui.dp(6), 0, 0);
        ac.addView(ad);
        ac.setOnClickListener(v -> eng.selectRoom(""));

        for (RoomStore.Room r : eng.store.all()) {
            boolean sel = !auto && r.name.equals(eng.selectedRoom());
            LinearLayout c = roomCard(sel);
            LinearLayout t = new LinearLayout(this);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.addView(Ui.text(this, r.name, 19, sel ? Ui.ACCENT : Ui.TEXT, Ui.LIGHT), new LinearLayout.LayoutParams(0, WRAP, 1));
            TextView comp = Ui.text(this, "", 13, Ui.TEXT2, Ui.REGULAR);
            t.addView(comp);
            roomCompatTexts.add(comp);
            roomCompatNames.add(r.name);
            c.addView(t);
            TextView m = Ui.text(this, String.format(Locale.getDefault(),
                    "Base %.1f dBm  ·  ruído ±%.2f dB  ·  σ %.2f", r.median, r.noise, r.sigma), 13, Ui.TEXT2, Ui.REGULAR);
            m.setPadding(0, Ui.dp(8), 0, 0);
            c.addView(m);
            TextView dt = Ui.text(this, "Calibrado em " + ddmm.format(new Date(r.calibratedAt)) + "  ·  " + r.samples + " amostras",
                    12, Ui.TEXT3, Ui.REGULAR);
            dt.setPadding(0, Ui.dp(4), 0, 0);
            c.addView(dt);
            if (eng.baseRestored(r)) {
                TextView bl = Ui.text(this, String.format(Locale.getDefault(),
                        "Base atual %.1f dBm · reancorada ao ambiente", eng.currentBase(r)), 12.5f, Ui.ACCENT, Ui.REGULAR);
                bl.setPadding(0, Ui.dp(6), 0, 0);
                c.addView(bl);
            }
            if (r.contaminated) {
                TextView wn = Ui.text(this, "Houve movimento durante a calibração. Recomendo recalibrar.", 12.5f, Ui.WARM, Ui.REGULAR);
                wn.setPadding(0, Ui.dp(8), 0, 0);
                c.addView(wn);
            }
            LinearLayout acts = new LinearLayout(this);
            acts.setGravity(Gravity.END);
            TextView rec = quietButton("Recalibrar", Ui.ACCENT);
            rec.setOnClickListener(v -> askCalibration(r.name));
            acts.addView(rec);
            TextView ren = quietButton("Renomear", Ui.TEXT2);
            ren.setOnClickListener(v -> askRename(r.name));
            acts.addView(ren, Ui.lpm(WRAP, WRAP, 8, 0, 0, 0));
            TextView del = quietButton("Excluir", Ui.ALERT);
            del.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle("Excluir " + r.name + "?")
                    .setMessage("A assinatura de sinal deste cômodo será apagada.")
                    .setPositiveButton("Excluir", (dd, w) -> eng.deleteRoom(r.name))
                    .setNegativeButton("Cancelar", null).show());
            acts.addView(del, Ui.lpm(WRAP, WRAP, 8, 0, 0, 0));
            c.addView(acts, Ui.lpm(MATCH, WRAP, 0, 12, 0, 0));
            c.setOnClickListener(v -> eng.selectRoom(r.name));
        }
    }

    private LinearLayout roomCard(boolean selected) {
        LinearLayout c = card(roomsContainer);
        if (selected) {
            GradientDrawable g = Ui.card();
            g.setStroke(Ui.dp(1.2f), Ui.alpha(Ui.ACCENT, 160));
            c.setBackground(g);
        }
        c.setClickable(true);
        return c;
    }

    private void updateRooms() {
        if (eng.calibrating) {
            calCard.setVisibility(View.VISIBLE);
            tvCalMsg.setText(eng.calRecording
                    ? "Medindo " + eng.calName + " vazio · " + eng.calLeft + " s"
                    : "Saia do cômodo · início em " + eng.calLeft + " s");
            calBar.setProgress((int) (eng.calProgress * 1000));
        } else calCard.setVisibility(View.GONE);
        for (int i = 0; i < roomCompatNames.size(); i++) {
            RoomStore.Room r = eng.store.get(roomCompatNames.get(i));
            double c = r == null ? -1 : eng.compat(r);
            roomCompatTexts.get(i).setText(c >= 0 ? String.format(Locale.getDefault(), "%.0f%%", c) : "");
        }
    }

    private void askCalibration(String prefill) {
        if (eng.calibrating) {
            Toast.makeText(this, "Já existe uma calibração em andamento.", Toast.LENGTH_SHORT).show();
            return;
        }
        EditText et = new EditText(this);
        et.setHint("Sala, Quarto, Cozinha…");
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        et.setSingleLine(true);
        if (prefill != null) et.setText(prefill);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(Ui.dp(22), Ui.dp(8), Ui.dp(22), 0);
        box.addView(et);
        new AlertDialog.Builder(this)
                .setTitle("Calibrar cômodo")
                .setMessage("Deixe o celular parado no lugar onde ele vai ficar. Depois de iniciar, você terá "
                        + eng.calDelay() + " s para sair. A medição dura " + eng.calDuration() + " s.")
                .setView(box)
                .setPositiveButton("Iniciar", (d, w) -> {
                    String n = et.getText().toString().trim();
                    if (n.isEmpty()) { Toast.makeText(this, "Informe um nome.", Toast.LENGTH_SHORT).show(); return; }
                    tvCalResult.setVisibility(View.GONE);
                    eng.startCalibration(n);
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void askRename(String name) {
        EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        et.setSingleLine(true);
        et.setText(name);
        et.setSelection(name.length());
        FrameLayout box = new FrameLayout(this);
        box.setPadding(Ui.dp(22), Ui.dp(8), Ui.dp(22), 0);
        box.addView(et);
        new AlertDialog.Builder(this)
                .setTitle("Renomear cômodo")
                .setMessage("A calibração, a base e os eventos deste cômodo são mantidos.")
                .setView(box)
                .setPositiveButton("Salvar", (d, w) -> renameRoom(name, et.getText().toString()))
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void renameRoom(String from, String to) {
        if (!eng.renameRoom(from, to))
            Toast.makeText(this, "Nome vazio, igual ou já usado por outro cômodo.", Toast.LENGTH_SHORT).show();
    }

    // =================================================================== GRÁFICOS

    private View buildGraphs() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = page(sv, "Gráficos", "Cada ponto é uma leitura. A cor mostra o quanto ela se afasta do padrão calibrado.");
        gRssi = new GraphView(this, "Sinal · RSSI", "dBm", 4f);
        gScore = new GraphView(this, "Índice de perturbação", "índice", 1.5f);
        gScore.setThreshold(eng.threshold());
        col.addView(segmented(new String[]{"1 min", "2 min", "5 min"}, 1, i -> {
            long ms = i == 0 ? 60_000 : i == 1 ? 120_000 : 300_000;
            gRssi.setWindowMs(ms);
            gScore.setWindowMs(ms);
        }), Ui.lpm(MATCH, WRAP, 0, 0, 0, 14));
        LinearLayout c1 = card(col);
        c1.setPadding(Ui.dp(10), Ui.dp(14), Ui.dp(10), Ui.dp(10));
        c1.addView(gRssi);
        TextView l1 = Ui.text(this, "Faixa clara: tolerância em torno da base do cômodo vazio.", 12, Ui.TEXT3, Ui.REGULAR);
        l1.setPadding(Ui.dp(8), Ui.dp(6), 0, 0);
        c1.addView(l1);
        LinearLayout c2 = card(col);
        c2.setPadding(Ui.dp(10), Ui.dp(14), Ui.dp(10), Ui.dp(10));
        c2.addView(gScore);
        TextView l2 = Ui.text(this, "Tracejado: limiar de detecção. Áreas âmbar: movimento registrado.", 12, Ui.TEXT3, Ui.REGULAR);
        l2.setPadding(Ui.dp(8), Ui.dp(6), 0, 0);
        c2.addView(l2);
        return sv;
    }

    private interface IntCb { void on(int i); }

    private LinearLayout segmented(String[] items, int initial, IntCb cb) {
        LinearLayout seg = new LinearLayout(this);
        seg.setBackground(Ui.round(0xFF0E1217, Ui.LINE, 100));
        seg.setPadding(Ui.dp(3), Ui.dp(3), Ui.dp(3), Ui.dp(3));
        TextView[] tvs = new TextView[items.length];
        for (int i = 0; i < items.length; i++) {
            TextView t = Ui.text(this, items[i], 13, Ui.TEXT2, Ui.MEDIUM);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, Ui.dp(9), 0, Ui.dp(9));
            tvs[i] = t;
            final int idx = i;
            t.setOnClickListener(v -> {
                for (int k = 0; k < tvs.length; k++) styleSeg(tvs[k], k == idx);
                cb.on(idx);
            });
            styleSeg(t, i == initial);
            seg.addView(t, new LinearLayout.LayoutParams(0, WRAP, 1));
        }
        return seg;
    }

    private void styleSeg(TextView t, boolean on) {
        t.setTextColor(on ? Ui.TEXT : Ui.TEXT2);
        t.setBackground(on ? Ui.round(Ui.SURFACE_HI, Ui.alpha(Ui.ACCENT, 70), 100) : null);
    }

    // =================================================================== HISTÓRICO

    private View buildHistory() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = page(sv, "Histórico", null);
        LinearLayout tiles = new LinearLayout(this);
        tileCount = tile(tiles, "Hoje");
        tileLast = tile(tiles, "Último");
        tileTotal = tile(tiles, "Duração");
        col.addView(tiles, Ui.lpm(MATCH, WRAP, 0, 8, 0, 20));
        col.addView(Ui.caps(this, "Eventos"), Ui.lpm(WRAP, WRAP, 2, 0, 0, 10));
        eventsContainer = new LinearLayout(this);
        eventsContainer.setOrientation(LinearLayout.VERTICAL);
        col.addView(eventsContainer);

        LinearLayout acts = new LinearLayout(this);
        TextView exp = primaryButton("Exportar CSV");
        exp.setOnClickListener(v -> Toast.makeText(this, eng.exportCsv(), Toast.LENGTH_LONG).show());
        acts.addView(exp, new LinearLayout.LayoutParams(0, WRAP, 1));
        TextView clr = quietButton("Limpar", Ui.ALERT);
        clr.setPadding(Ui.dp(22), Ui.dp(12), Ui.dp(22), Ui.dp(12));
        clr.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Limpar histórico?")
                .setMessage("Os eventos registrados serão apagados. O arquivo CSV é mantido.")
                .setPositiveButton("Limpar", (d, w) -> { eng.clearEvents(); rebuildEvents(); })
                .setNegativeButton("Cancelar", null).show());
        acts.addView(clr, Ui.lpm(WRAP, WRAP, 10, 0, 0, 0));
        col.addView(acts, Ui.lpm(MATCH, WRAP, 0, 16, 0, 10));
        TextView note = Ui.text(this, "Cada leitura também é gravada em CSV. Exportar copia o arquivo do dia para Downloads.",
                12, Ui.TEXT3, Ui.LIGHT);
        note.setLineSpacing(Ui.dp(3), 1);
        col.addView(note);
        return sv;
    }

    private TextView tile(LinearLayout parent, String label) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setBackground(Ui.card());
        t.setPadding(Ui.dp(14), Ui.dp(14), Ui.dp(14), Ui.dp(14));
        t.addView(Ui.caps(this, label));
        TextView v = Ui.text(this, "—", 22, Ui.TEXT, Ui.LIGHT);
        v.setSingleLine(true);
        v.setPadding(0, Ui.dp(10), 0, 0);
        t.addView(v);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, WRAP, 1);
        p.setMargins(parent.getChildCount() == 0 ? 0 : Ui.dp(6), 0, 0, 0);
        parent.addView(t, p);
        return v;
    }

    private void rebuildEvents() {
        eventsContainer.removeAllViews();
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        long today = cal.getTimeInMillis();
        int count = 0;
        long total = 0;
        for (SensorEngine.Event e : eng.events) if (e.start >= today) { count++; total += e.end - e.start; }
        tileCount.setText(String.valueOf(count));
        tileTotal.setText(total < 60_000 ? (total / 1000) + " s" : (total / 60_000) + " min");
        tileLast.setText(eng.events.isEmpty() ? "—" : ago(eng.events.get(0).end));

        if (eng.events.isEmpty()) {
            TextView t = Ui.text(this, "Nenhum movimento registrado ainda.", 15, Ui.TEXT3, Ui.LIGHT);
            t.setPadding(Ui.dp(2), Ui.dp(8), 0, Ui.dp(8));
            eventsContainer.addView(t);
            return;
        }
        LinearLayout c = card(eventsContainer);
        c.setPadding(Ui.dp(18), Ui.dp(4), Ui.dp(18), Ui.dp(4));
        int n = Math.min(eng.events.size(), 100);
        for (int i = 0; i < n; i++) {
            SensorEngine.Event e = eng.events.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Ui.dp(12), 0, Ui.dp(12));
            TextView time = Ui.text(this, hhmm.format(new Date(e.start)), 20, Ui.TEXT, Ui.LIGHT);
            row.addView(time, new LinearLayout.LayoutParams(Ui.dp(72), WRAP));
            LinearLayout mid = new LinearLayout(this);
            mid.setOrientation(LinearLayout.VERTICAL);
            mid.addView(Ui.text(this, e.room, 15, Ui.TEXT, Ui.REGULAR));
            TextView sub = Ui.text(this, new SimpleDateFormat("dd/MM", Locale.getDefault()).format(new Date(e.start))
                    + "  ·  " + Math.max(1, (e.end - e.start) / 1000) + " s", 12, Ui.TEXT3, Ui.REGULAR);
            sub.setPadding(0, Ui.dp(3), 0, 0);
            mid.addView(sub);
            row.addView(mid, new LinearLayout.LayoutParams(0, WRAP, 1));
            TextView pk = Ui.text(this, String.format(Locale.getDefault(), "%.1f×", e.peak / eng.threshold()), 14,
                    e.peak / eng.threshold() > 2 ? Ui.WARM : Ui.TEXT2, Ui.MEDIUM);
            row.addView(pk);
            c.addView(row);
            if (i < n - 1) {
                View dv = new View(this);
                dv.setBackgroundColor(Ui.LINE);
                c.addView(dv, new LinearLayout.LayoutParams(MATCH, Math.max(1, Ui.dp(0.6f))));
            }
        }
    }

    private String ago(long t) {
        long s = (System.currentTimeMillis() - t) / 1000;
        if (s < 60) return s + " s";
        if (s < 3600) return (s / 60) + " min";
        if (s < 86400) return (s / 3600) + " h";
        return (s / 86400) + " d";
    }

    // =================================================================== AJUSTES

    private View buildSettings() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = page(sv, "Ajustes", null);

        LinearLayout det = card(col);
        det.addView(Ui.caps(this, "Detecção"));
        LinearLayout sr = new LinearLayout(this);
        sr.setGravity(Gravity.CENTER_VERTICAL);
        sr.setPadding(0, Ui.dp(14), 0, 0);
        sr.addView(Ui.text(this, "Sensibilidade", 16, Ui.TEXT, Ui.REGULAR), new LinearLayout.LayoutParams(0, WRAP, 1));
        tvSensValue = Ui.text(this, "", 14, Ui.ACCENT, Ui.MEDIUM);
        sr.addView(tvSensValue);
        det.addView(sr);
        SeekBar sb = new SeekBar(this);
        sb.setMax(100);
        sb.setProgress(eng.sensitivity());
        sb.setProgressTintList(ColorStateList.valueOf(Ui.ACCENT));
        sb.setThumbTintList(ColorStateList.valueOf(Ui.TEXT));
        sb.setProgressBackgroundTintList(ColorStateList.valueOf(Ui.TEXT3));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean u) {
                if (u) eng.setSensitivity(p);
                updateSensLabel();
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        det.addView(sb, Ui.lpm(MATCH, WRAP, -12, 12, -12, 8));
        TextView sd = Ui.text(this, "Mais sensível detecta movimentos menores, mas pode gerar alarmes falsos.", 13, Ui.TEXT3, Ui.LIGHT);
        sd.setLineSpacing(Ui.dp(3), 1);
        det.addView(sd);
        updateSensLabel();

        LinearLayout cal = card(col);
        cal.addView(Ui.caps(this, "Calibração"));
        cal.addView(Ui.text(this, "Tempo para sair do cômodo", 15, Ui.TEXT, Ui.REGULAR), Ui.lpm(WRAP, WRAP, 0, 14, 0, 10));
        int[] delays = {5, 10, 20};
        cal.addView(segmented(new String[]{"5 s", "10 s", "20 s"}, indexOf(delays, eng.calDelay(), 1),
                i -> eng.setCalDelay(delays[i])));
        cal.addView(Ui.text(this, "Duração da medição", 15, Ui.TEXT, Ui.REGULAR), Ui.lpm(WRAP, WRAP, 0, 18, 0, 10));
        int[] durs = {30, 60, 120};
        cal.addView(segmented(new String[]{"30 s", "60 s", "120 s"}, indexOf(durs, eng.calDuration(), 1),
                i -> eng.setCalDuration(durs[i])));

        LinearLayout beh = card(col);
        beh.addView(Ui.caps(this, "Comportamento"));
        beh.addView(switchRow("Vibrar ao detectar", "Um toque curto quando um movimento começa.",
                eng.vibrate(), eng::setVibrate));
        beh.addView(switchRow("Tráfego com o roteador", "Pacotes pequenos mantêm o rádio ativo e aumentam a taxa de leituras.",
                eng.traffic(), eng::setTrafficEnabled));
        beh.addView(switchRow("Manter tela ligada", "Recomendado enquanto o celular estiver monitorando.",
                eng.keepScreen(), v -> { eng.setKeepScreen(v); applyKeepScreen(); }));

        LinearLayout hc = card(col);
        hc.addView(Ui.caps(this, "Home Assistant"));
        TextView hd = Ui.text(this, "Mostra pessoas e posições de um radar LD2450 (ESPHome) e o estado de um sensor de presença.",
                13, Ui.TEXT3, Ui.LIGHT);
        hd.setLineSpacing(Ui.dp(3), 1);
        hd.setPadding(0, Ui.dp(10), 0, Ui.dp(4));
        hc.addView(hd);
        String[][] fields = {
                {"url", "Endereço", "http://homeassistant.local:8123"},
                {"token", "Token de acesso", "Perfil → Segurança → Tokens de acesso de longa duração"},
                {"radar", "Radar LD2450 (dispositivo)", "ld2450_escritorio"},
                {"presence", "Sensor de presença", "binary_sensor.pir_motion_sensor_movimento"}};
        for (int i = 0; i < fields.length; i++) hc.addView(haRow(i, fields[i][0], fields[i][1], fields[i][2]));
        tvHaStatus = Ui.text(this, "", 13, Ui.TEXT2, Ui.REGULAR);
        tvHaStatus.setPadding(0, Ui.dp(14), 0, 0);
        hc.addView(tvHaStatus);
        updateHaStatus();

        LinearLayout mc = card(col);
        mc.addView(Ui.caps(this, "Publicar no Home Assistant · MQTT"));
        TextView md = Ui.text(this, "O celular aparece como o dispositivo Sensor Wi-Fi no Escritório, com movimento, sinal, desvio e cômodo.",
                13, Ui.TEXT3, Ui.LIGHT);
        md.setLineSpacing(Ui.dp(3), 1);
        md.setPadding(0, Ui.dp(10), 0, Ui.dp(4));
        mc.addView(md);
        mc.addView(mqRow(0, "host", "Broker", "homeassistant.local:1883"));
        mc.addView(mqRow(1, "user", "Usuário", "usuário do broker"));
        mc.addView(mqRow(2, "pass", "Senha", "senha do broker"));
        tvMqStatus = Ui.text(this, "", 13, Ui.TEXT2, Ui.REGULAR);
        tvMqStatus.setPadding(0, Ui.dp(14), 0, 0);
        mc.addView(tvMqStatus);
        updateMqStatus();

        TextView pin = primaryButton("Adicionar atalho à tela inicial");
        pin.setOnClickListener(v -> pinShortcut());
        col.addView(pin, Ui.lpm(MATCH, WRAP, 0, 0, 0, 12));

        LinearLayout ap = card(col);
        ap.addView(Ui.caps(this, "Aparência"));
        ap.addView(Ui.text(this, "Textura de fundo", 15, Ui.TEXT, Ui.REGULAR), Ui.lpm(WRAP, WRAP, 0, 14, 0, 10));
        ap.addView(segmented(new String[]{"Rocha", "Malha", "Liso"}, eng.bgStyle(),
                i -> { eng.setBgStyle(i); applyBackground(); }));
        ap.addView(Ui.text(this, "Intensidade", 15, Ui.TEXT, Ui.REGULAR), Ui.lpm(WRAP, WRAP, 0, 18, 0, 10));
        ap.addView(segmented(new String[]{"Sutil", "Média", "Forte"}, eng.bgIntensity(),
                i -> { eng.setBgIntensity(i); applyBackground(); }));

        LinearLayout dg = card(col);
        dg.addView(Ui.caps(this, "Diagnóstico"));
        tvDiag = Ui.text(this, "", 13, Ui.TEXT2, Ui.REGULAR);
        tvDiag.setLineSpacing(Ui.dp(5), 1);
        tvDiag.setPadding(0, Ui.dp(12), 0, 0);
        tvDiag.setTextIsSelectable(true);
        dg.addView(tvDiag);

        LinearLayout ab = card(col);
        ab.addView(Ui.caps(this, "Sobre"));
        TextView at = Ui.text(this, "O Sensor Wi-Fi detecta movimento pelas variações da intensidade do sinal (RSSI) "
                + "entre o celular e o roteador. Ele percebe pessoas em movimento, principalmente entre os dois aparelhos, "
                + "mas tem dificuldade com pessoas paradas.", 13, Ui.TEXT2, Ui.LIGHT);
        at.setLineSpacing(Ui.dp(3), 1);
        at.setPadding(0, Ui.dp(12), 0, 0);
        ab.addView(at);
        return sv;
    }

    // ---- Home Assistant

    /** Configuração por ADB: am start ... --es haUrl URL --es haToken TOKEN --es haRadar DISP --es haPresence ENTIDADE */
    private void applyHaExtras(android.content.Intent it) {
        if (it == null) return;
        String[][] map = {{"haUrl", "url"}, {"haToken", "token"}, {"haRadar", "radar"}, {"haPresence", "presence"}};
        for (String[] m : map) if (it.hasExtra(m[0])) ha.set(m[1], it.getStringExtra(m[0]));
        String[][] mq = {{"mqttHost", "host"}, {"mqttUser", "user"}, {"mqttPass", "pass"}};
        for (String[] m : mq) if (it.hasExtra(m[0])) mqtt.set(m[1], it.getStringExtra(m[0]));
    }

    /** am start ... --es renameRoom "Antigo" --es renameTo "Novo" (depois da interface montada). */
    private void applyRenameExtra(android.content.Intent it) {
        if (it != null && it.hasExtra("renameRoom") && it.hasExtra("renameTo"))
            renameRoom(it.getStringExtra("renameRoom"), it.getStringExtra("renameTo"));
    }

    @Override
    protected void onNewIntent(android.content.Intent it) {
        super.onNewIntent(it);
        applyHaExtras(it);
        applyRenameExtra(it);
        refreshHaRows();
    }

    private String haValue(String key) {
        String v = key.equals("url") ? ha.url() : key.equals("token") ? ha.token()
                : key.equals("radar") ? ha.radar() : ha.presenceEntity();
        if (v.isEmpty()) return "não definido";
        if (key.equals("token")) return "••••••" + v.substring(Math.max(0, v.length() - 4));
        return v;
    }

    private View haRow(int idx, String key, String title, String hint) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(0, Ui.dp(12), 0, Ui.dp(4));
        r.addView(Ui.text(this, title, 15, Ui.TEXT, Ui.REGULAR));
        TextView v = Ui.text(this, haValue(key), 13, Ui.ACCENT, Ui.REGULAR);
        v.setSingleLine(true);
        v.setPadding(0, Ui.dp(3), 0, 0);
        r.addView(v);
        haValues[idx] = v;
        r.setTag(key);
        r.setOnClickListener(x -> editHa(key, title, hint));
        return r;
    }

    private String mqValue(String key) {
        String v = key.equals("host") ? mqtt.hostPort() : key.equals("user") ? mqtt.user() : mqtt.pass();
        if (v.isEmpty()) return "não definido";
        return key.equals("pass") ? "••••••••" : v;
    }

    private View mqRow(int idx, String key, String title, String hint) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(0, Ui.dp(12), 0, Ui.dp(4));
        r.addView(Ui.text(this, title, 15, Ui.TEXT, Ui.REGULAR));
        TextView v = Ui.text(this, mqValue(key), 13, Ui.ACCENT, Ui.REGULAR);
        v.setSingleLine(true);
        v.setPadding(0, Ui.dp(3), 0, 0);
        r.addView(v);
        mqValues[idx] = v;
        r.setOnClickListener(x -> {
            EditText et = new EditText(this);
            et.setHint(hint);
            et.setSingleLine(true);
            et.setInputType(key.equals("pass") ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                    : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            if (!key.equals("pass")) et.setText(key.equals("host") ? mqtt.hostPort() : mqtt.user());
            FrameLayout box = new FrameLayout(this);
            box.setPadding(Ui.dp(22), Ui.dp(8), Ui.dp(22), 0);
            box.addView(et);
            new AlertDialog.Builder(this).setTitle(title).setView(box)
                    .setPositiveButton("Salvar", (d, w) -> { mqtt.set(key, et.getText().toString()); refreshHaRows(); })
                    .setNeutralButton("Limpar", (d, w) -> { mqtt.set(key, ""); refreshHaRows(); })
                    .setNegativeButton("Cancelar", null)
                    .show();
        });
        return r;
    }

    private void updateMqStatus() {
        if (tvMqStatus == null) return;
        if (!mqtt.configured()) {
            tvMqStatus.setText("Informe o broker e o usuário MQTT para publicar o sensor no Home Assistant.");
            tvMqStatus.setTextColor(Ui.TEXT3);
        } else if (mqtt.connected) {
            tvMqStatus.setText("Publicando  ·  dispositivo \"Sensor Wi-Fi\" no Escritório");
            tvMqStatus.setTextColor(Ui.OK);
        } else {
            tvMqStatus.setText(mqtt.status.isEmpty() ? "Conectando…" : "Erro: " + mqtt.status);
            tvMqStatus.setTextColor(mqtt.status.isEmpty() ? Ui.TEXT2 : Ui.WARM);
        }
    }

    private void refreshHaRows() {
        String[] mk = {"host", "user", "pass"};
        for (int i = 0; i < 3; i++) if (mqValues[i] != null) mqValues[i].setText(mqValue(mk[i]));
        updateMqStatus();
        String[] keys = {"url", "token", "radar", "presence"};
        for (int i = 0; i < 4; i++) if (haValues[i] != null) haValues[i].setText(haValue(keys[i]));
        updateHaStatus();
    }

    private void editHa(String key, String title, String hint) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setSingleLine(true);
        et.setInputType(key.equals("token") ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                : key.equals("url") ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        if (!key.equals("token")) et.setText(key.equals("url") ? ha.url() : key.equals("radar") ? ha.radar() : ha.presenceEntity());
        FrameLayout box = new FrameLayout(this);
        box.setPadding(Ui.dp(22), Ui.dp(8), Ui.dp(22), 0);
        box.addView(et);
        String msg = key.equals("token") ? "Crie no Home Assistant em Perfil → Segurança → Tokens de acesso de longa duração e cole aqui."
                : key.equals("radar") ? "Nome do dispositivo ESPHome do LD2450, como aparece nas entidades (sensor.<nome>_presence_target_count)."
                : key.equals("presence") ? "Entidade binary_sensor de presença ou movimento. Deixe vazio para não usar."
                : "Endereço do Home Assistant na rede local.";
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(msg)
                .setView(box)
                .setPositiveButton("Salvar", (d, w) -> { ha.set(key, et.getText().toString()); refreshHaRows(); })
                .setNeutralButton("Limpar", (d, w) -> { ha.set(key, ""); refreshHaRows(); })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void updateHaStatus() {
        if (tvHaStatus == null) return;
        if (!ha.configured()) {
            tvHaStatus.setText("Informe o endereço, o token e ao menos o radar ou o sensor de presença.");
            tvHaStatus.setTextColor(Ui.TEXT3);
        } else {
            tvHaStatus.setText(ha.ok ? "Conectado  ·  " + haSummary() : ha.error.isEmpty() ? "Conectando…" : "Erro: " + ha.error);
            tvHaStatus.setTextColor(ha.ok ? Ui.OK : ha.error.isEmpty() ? Ui.TEXT2 : Ui.WARM);
        }
    }

    private static String pessoas(int n) { return n == 1 ? "1 pessoa" : n + " pessoas"; }

    private float nearestM() {
        float best = Float.NaN;
        for (int i = 0; i < Math.max(ha.count, 0); i++) {
            float dm = (float) Math.hypot(ha.tx[i], ha.ty[i]) / 1000f;
            if (Float.isNaN(best) || dm < best) best = dm;
        }
        return best;
    }

    private String haSummary() {
        if (!ha.ok) return "Home Assistant: " + (ha.error.isEmpty() ? "conectando…" : ha.error);
        StringBuilder sb = new StringBuilder();
        if (ha.radarEnabled() && ha.count >= 0) {
            sb.append("Radar: ").append(ha.count == 0 ? "ninguém" : pessoas(ha.count));
            float n = nearestM();
            if (!Float.isNaN(n)) sb.append(String.format(Locale.getDefault(), ", mais próxima a %.1f m", n));
        }
        if (!ha.presenceEntity().isEmpty()) {
            if (sb.length() > 0) sb.append("  ·  ");
            sb.append(presencePart());
        }
        return sb.toString();
    }

    private String presencePart() {
        if (ha.presenceEntity().isEmpty()) return "";
        return (ha.presenceName.isEmpty() ? ha.presenceEntity() : ha.presenceName) + ": "
                + (ha.presence == 1 ? "presença" : ha.presence == 0 ? "livre" : "indisponível");
    }

    private void feedTargets(OrbView o) {
        o.setTargets(ha.tx, ha.ty, ha.radarEnabled() && ha.ok ? ha.count : -1);
    }

    /** Pede ao launcher um atalho fixado na tela inicial (o sistema mostra a confirmação). */
    private void pinShortcut() {
        android.content.pm.ShortcutManager sm = getSystemService(android.content.pm.ShortcutManager.class);
        if (sm == null || !sm.isRequestPinShortcutSupported()) {
            Toast.makeText(this, "Este launcher não aceita atalhos fixados.", Toast.LENGTH_LONG).show();
            return;
        }
        android.content.Intent it = new android.content.Intent(this, MainActivity.class)
                .setAction(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_LAUNCHER);
        android.content.pm.ShortcutInfo si = new android.content.pm.ShortcutInfo.Builder(this, "monitor")
                .setShortLabel("Sensor Wi-Fi")
                .setLongLabel("Sensor Wi-Fi · monitoramento")
                .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_launcher))
                .setIntent(it)
                .build();
        sm.requestPinShortcut(si, null);
    }

    private interface BoolCb { void on(boolean b); }

    private View switchRow(String title, String sub, boolean value, BoolCb cb) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(14), 0, 0);
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL);
        tx.addView(Ui.text(this, title, 15, Ui.TEXT, Ui.REGULAR));
        TextView s = Ui.text(this, sub, 12.5f, Ui.TEXT3, Ui.LIGHT);
        s.setPadding(0, Ui.dp(4), Ui.dp(12), 0);
        s.setLineSpacing(Ui.dp(2), 1);
        tx.addView(s);
        row.addView(tx, new LinearLayout.LayoutParams(0, WRAP, 1));
        Switch sw = new Switch(this);
        sw.setChecked(value);
        int[][] states = {{android.R.attr.state_checked}, {}};
        sw.setThumbTintList(new ColorStateList(states, new int[]{Ui.ACCENT, 0xFF8B95A3}));
        sw.setTrackTintList(new ColorStateList(states, new int[]{Ui.alpha(Ui.ACCENT, 110), 0xFF2A313B}));
        sw.setOnCheckedChangeListener((v, on) -> cb.on(on));
        row.addView(sw);
        return row;
    }

    private static int indexOf(int[] a, int v, int def) {
        for (int i = 0; i < a.length; i++) if (a[i] == v) return i;
        return def;
    }

    private void updateSensLabel() {
        tvSensValue.setText(String.format(Locale.getDefault(), "limiar %.2f", eng.threshold()));
        if (gScore != null) gScore.setThreshold(eng.threshold());
    }

    private void updateDiag() {
        tvDiag.setText(String.format(Locale.getDefault(),
                "Rede  %s\nBSSID  %s\nFrequência  %s\nVelocidade do link  %d Mbps\nFonte do RSSI  %s\n"
                        + "Intervalo entre leituras  %s\nTráfego auxiliar  %s\nRegistro  %s",
                eng.ssid.isEmpty() ? "—" : eng.ssid,
                eng.bssid.isEmpty() ? "—" : eng.bssid,
                eng.freq > 0 ? String.format(Locale.getDefault(), "%d MHz (canal %d)", eng.freq, SensorEngine.channel(eng.freq)) : "—",
                eng.link, eng.source,
                eng.updateInterval > 0 ? String.format(Locale.getDefault(), "%.1f s", eng.updateInterval) : "—",
                eng.trafficActive() ? "ligado" : "desligado",
                eng.csvFile != null ? eng.csvFile.getName() : "—"));
    }

    // =================================================================== callbacks do motor

    @Override
    public void onTick() {
        long now = System.currentTimeMillis();
        gRssi.setBand(eng.ref != null ? (float) (eng.base - eng.meanTol) : null,
                eng.ref != null ? (float) (eng.base + eng.meanTol) : null);
        if (eng.connected) {
            gRssi.add(now, (float) eng.rssi, eng.dev);
            gScore.add(now, (float) eng.score, eng.dev);
        }
        updateMotionSpans(now);
        mqtt.update(eng.motion, eng.connected ? eng.rssi : Double.NaN,
                eng.ref != null ? eng.score / eng.threshold() * 100 : Double.NaN, eng.ref != null ? eng.ref.name : "");
        feedOrb(orbL);
        feedTargets(orbL);
        feedTargets(orb);
        if (isLand) updateAmbient();
        else if (tab == 0) updateMonitor();
        else if (tab == 1) updateRooms();
        else if (tab == 4 && now % 1000 < SensorEngine.TICK_MS) { updateDiag(); updateHaStatus(); updateMqStatus(); }
        if (tab != 0) orb.push(eng.ref != null ? (float) (Math.abs(eng.rssi - eng.base) / eng.meanTol) : 0, 0, eng.motion, false);
    }

    private boolean spanOpen = false;

    private void updateMotionSpans(long now) {
        if (eng.motion && !spanOpen) { gRssi.startSpan(now); gScore.startSpan(now); spanOpen = true; }
        if (!eng.motion && spanOpen) { gRssi.endSpan(now); gScore.endSpan(now); spanOpen = false; }
    }

    @Override
    public void onEvent(SensorEngine.Event e) {
        if (tab == 3) rebuildEvents();
    }

    @Override
    public void onRoomsChanged() {
        rebuildMonitorRooms();
        rebuildRooms();
    }

    @Override
    public void onCalibrationDone(RoomStore.Room r, String message) {
        tvCalResult.setText(message);
        tvCalResult.setTextColor(r != null && !r.contaminated ? Ui.TEXT2 : Ui.WARM);
        tvCalResult.setVisibility(View.VISIBLE);
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
