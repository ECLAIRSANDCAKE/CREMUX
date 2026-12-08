package com.termux.app.ai;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Looks at everything the decompile tools wrote and sorts each file into "what is this for": a screen, a layout,
 * text and colours, sign-up and login code, network code, and so on. It never changes any file.
 *
 * <p>The sort is a heuristic, not a proof. Paths decide resources (res/layout is a layout). For code, one pass over
 * the first part of each file looks for telltale words and APIs ("signup", "FirebaseAuth", "setContentView",
 * "SharedPreferences") and scores them. Code can score in several lists at once, e.g. a LoginActivity is both a
 * screen and sign-in code, so it is listed under both. Obfuscated apps (classes called {@code a.b.c}) are
 * sorted by what the code does, not by its name; the report says how sure it is.
 *
 * <p>No Android classes are used here so the logic can be tested on a desktop.
 */
final class OutputReport {

    // ------------------------------------------------------------------ model

    enum Group {
        UI("UI"), LOGIC("Logic"), CONFIG("Manifest and config"), LIBS("Libraries"), OTHER("Other");

        final String label;

        Group(String label) {
            this.label = label;
        }
    }

    enum Cat {
        UI_SCREENS(Group.UI, "UI screens and views", "Activities, fragments, custom views and Compose screens"),
        UI_LAYOUTS(Group.UI, "Layouts and navigation", "res/layout, menus, navigation graphs, animations"),
        UI_TEXT(Group.UI, "Text, colors and themes", "res/values: strings, styles, colors"),
        UI_IMAGES(Group.UI, "Images, icons and fonts", "drawables, mipmaps, fonts, raw media"),
        AUTH(Group.LOGIC, "Login and sign-up", "Sign-up, sign-in, passwords, accounts, tokens, sessions"),
        NETWORK(Group.LOGIC, "Network and API", "HTTP clients, endpoints, sockets, JSON requests"),
        DATA(Group.LOGIC, "Storage and database", "Preferences, SQLite, Room, files, content providers"),
        PAYMENT(Group.LOGIC, "Payments and licence", "Billing, subscriptions, premium checks, licence"),
        SECURITY(Group.LOGIC, "Crypto and protection checks", "Encryption, root/emulator/tamper checks, SSL pinning"),
        BACKGROUND(Group.LOGIC, "Services and notifications", "Services, receivers, workers, push messages"),
        ADS(Group.LOGIC, "Ads and analytics", "Ad SDKs, analytics, crash reporting, trackers"),
        APP_LOGIC(Group.LOGIC, "Other app code", "App code with no stronger signal"),
        MANIFEST(Group.CONFIG, "Manifest and config", "AndroidManifest.xml, apktool.yml, res/xml settings"),
        TOOLINFO(Group.CONFIG, "Tool reports", "Triage, radare2, native-library and Ghidra output"),
        LIBRARY(Group.LIBS, "Third-party libraries", "androidx, kotlin, okhttp and other bundled libraries"),
        ASSETS(Group.OTHER, "Assets and other files", "assets/, native .so files, META-INF and the rest");

        final Group group;
        final String label;
        final String hint;

        Cat(Group group, String label, String hint) {
            this.group = group;
            this.label = label;
            this.hint = hint;
        }

        static Cat byId(String s) {
            for (Cat c : values()) if (c.name().equals(s)) return c;
            return ASSETS;
        }
    }

    /** One file of the decompiled output. */
    static final class Entry {
        /** Path relative to the output folder, for example {@code apktool/smali/by4.smali}. Always uses '/'. */
        @NonNull final String rel;
        final long size;
        /** The category with the highest score; the file's "main job". */
        @NonNull Cat primary = Cat.ASSETS;
        /** Every category the file scored in (always contains {@link #primary}). */
        @NonNull final Set<Cat> cats = java.util.EnumSet.noneOf(Cat.class);
        /** Highest score, 0 for path-decided files; useful as a rough confidence. */
        int score;
        /** The words that made the call, e.g. "signup, password". */
        @NonNull String why = "";
        /** Same class in the other tool (smali ↔ Java), null for none or for non-code. */
        @Nullable String twinKey;

        Entry(@NonNull String rel, long size) {
            this.rel = rel;
            this.size = size;
        }

        boolean isCode() {
            return rel.endsWith(".smali") || rel.endsWith(".java") || rel.endsWith(".kt");
        }

        @NonNull
        String name() {
            return rel.substring(rel.lastIndexOf('/') + 1);
        }
    }

    interface Progress {
        void onProgress(int done, int total);
    }

    /** The finished sort. */
    static final class Report {
        @NonNull final List<Entry> entries;
        @NonNull final Map<Cat, List<Entry>> byCat = new EnumMap<>(Cat.class);
        @NonNull final Map<String, Entry> byPath = new HashMap<>();
        @NonNull final Map<String, List<Entry>> byTwin = new HashMap<>();
        @NonNull String appPackage = "";
        boolean obfuscated;
        long totalBytes;

        Report(@NonNull List<Entry> entries) {
            this.entries = entries;
            for (Cat c : Cat.values()) byCat.put(c, new ArrayList<Entry>());
            for (Entry e : entries) {
                byPath.put(e.rel, e);
                totalBytes += e.size;
                for (Cat c : e.cats) byCat.get(c).add(e);
                if (e.twinKey != null) {
                    List<Entry> l = byTwin.get(e.twinKey);
                    if (l == null) byTwin.put(e.twinKey, l = new ArrayList<>(2));
                    l.add(e);
                }
            }
            for (List<Entry> l : byCat.values()) {
                Collections.sort(l, new Comparator<Entry>() {
                    @Override
                    public int compare(Entry a, Entry b) {
                        if (a.score != b.score) return b.score - a.score;
                        return a.rel.compareTo(b.rel);
                    }
                });
            }
        }

        long bytes(@NonNull List<Entry> l) {
            long n = 0;
            for (Entry e : l) n += e.size;
            return n;
        }

        /**
         * The files a selection really means: the picked paths, plus (when {@code twins}) the same class in the
         * other tool's output, so a Java file picked from jadx also brings its smali (the part that can be rebuilt).
         */
        @NonNull
        List<Entry> expand(@NonNull Set<String> picked, boolean twins) {
            Set<String> seen = new HashSet<>();
            List<Entry> out = new ArrayList<>();
            for (String p : picked) {
                Entry e = byPath.get(p);
                if (e == null || !seen.add(e.rel)) continue;
                out.add(e);
                if (twins && e.twinKey != null) {
                    List<Entry> l = byTwin.get(e.twinKey);
                    if (l != null) for (Entry t : l) if (seen.add(t.rel)) out.add(t);
                }
            }
            Collections.sort(out, new Comparator<Entry>() {
                @Override
                public int compare(Entry a, Entry b) {
                    return a.rel.compareTo(b.rel);
                }
            });
            return out;
        }
    }

    static final String DIR = "_report";
    private static final String TSV = "files.tsv";
    private static final String MD = "report.md";
    /** A file scoring at least this much in a category is listed there. */
    static final int THRESHOLD = 6;
    private static final int MAX_READ = 64 * 1024;

    private OutputReport() { }

    // ------------------------------------------------------------ signal table

    /** One group of words that point at a category. Needles are lower-case; matching ignores case. */
    private static final class Sig {
        final Cat cat;
        final int weight;
        /** Too common inside code to mean anything ("activity"); only counted in the file's path. */
        final boolean pathOnly;
        final String[] needles;

        Sig(Cat cat, int weight, String... needles) {
            this(cat, weight, false, needles);
        }

        Sig(Cat cat, int weight, boolean pathOnly, String... needles) {
            this.cat = cat;
            this.weight = weight;
            this.pathOnly = pathOnly;
            this.needles = needles;
        }
    }

    private static final Sig[] SIGS = {
        // ---- screens / views
        new Sig(Cat.UI_SCREENS, 5, "landroid/app/activity;", "landroidx/appcompat/app/appcompatactivity",
            "landroidx/activity/componentactivity", "landroidx/fragment/app/fragment;", "landroid/app/fragment;",
            "landroidx/fragment/app/dialogfragment", "composablesingletons"),
        new Sig(Cat.UI_SCREENS, 4, "setcontentview", "oncreateview", "onbindviewholder", "landroid/view/layoutinflater",
            "findviewbyid", "ondraw(", "landroid/app/dialog;", "landroidx/compose/runtime/composer;", "recyclerview$adapter",
            "recyclerview$viewholder", "onviewcreated", "viewbinding"),
        new Sig(Cat.UI_SCREENS, 2, "landroid/widget/", "landroid/view/view;", "landroid/view/viewgroup", "setonclicklistener",
            "landroidx/compose/foundation/layout", "landroidx/compose/material", "landroidx/compose/ui/graphics",
            "onmeasure", "onlayout", "navhost", "landroidx/navigation", "onclick(", "settext"),
        new Sig(Cat.UI_SCREENS, 4, true, "activity", "fragment", "screen", "dialog", "splash", "onboarding", "adapter",
            "viewholder", "composable", "view"),
        // ---- sign-up / login / account
        new Sig(Cat.AUTH, 6, "signup", "sign_up", "sign-up", "signin", "sign_in", "sign-in", "login", "log_in", "createaccount",
            "create_account", "forgotpassword", "forgot_password", "resetpassword", "reset_password", "firebaseauth",
            "googlesignin", "oauth", "verificationcode", "verification_code", "one_time_password", "onetimepassword",
            "registration", "userregister", "registeruser", "changepassword", "confirmpassword"),
        new Sig(Cat.AUTH, 4, "password", "passwd", "authenticat", "refreshtoken", "refresh_token", "jwt", "usercredential",
            "biometricprompt", "sessiontoken", "session_token", "logout", "signout", "sign_out"),
        new Sig(Cat.AUTH, 2, "username", "credential", "accesstoken", "access_token", "bearer", "email", "phonenumber",
            "fingerprint", "account"),
        // ---- network
        new Sig(Cat.NETWORK, 6, "lokhttp3/okhttpclient", "lretrofit2/", "ljava/net/httpurlconnection", "websocket",
            "volley", "graphql", "lio/ktor/client", "grpc"),
        new Sig(Cat.NETWORK, 4, "lokhttp3/", "ljavax/net/ssl/", "https://", "http://", "application/json", "content-type",
            "ljava/net/socket", "ljava/net/url;", "baseurl", "base_url", "apiservice", "endpoint"),
        new Sig(Cat.NETWORK, 2, "authorization", "ljava/net/inetaddress", "okio/", "/api/", "useragent", "user-agent", "timeout"),
        // ---- storage
        new Sig(Cat.DATA, 6, "landroidx/room/", "landroid/database/sqlite", "sharedpreferences", "datastore", "landroidx/datastore",
            "contentprovider", "objectbox", "mmkv", "lio/realm"),
        new Sig(Cat.DATA, 3, "landroid/database/", "contentresolver", "getfilesdir", "getexternalfilesdir", "fileoutputstream",
            "fileinputstream", "getcachedir"),
        new Sig(Cat.DATA, 4, true, "repository", "dao", "database", "storage", "preferences"),
        // ---- payments / licence
        new Sig(Cat.PAYMENT, 8, "billingclient", "paywall", "revenuecat", "razorpay", "skudetails", "lcom/stripe", "paypal"),
        new Sig(Cat.PAYMENT, 4, "purchase", "subscription", "premium", "payment", "checkout", "licens", "inapp", "in_app",
            "productdetails", "coupon", "isvip"),
        // ---- crypto and protection
        new Sig(Cat.SECURITY, 8, "certificatepinner", "rootbeer", "/system/xbin/su", "supersu", "magisk", "playintegrity",
            "safetynet", "getsigninginfo", "signingcertificate", "isdebuggerconnected", "isrooted", "isemulator", "tamper"),
        new Sig(Cat.SECURITY, 4, "ljavax/crypto/", "messagedigest", "secretkeyspec", "androidkeystore", "x509trustmanager",
            "checkserverstrusted", "hmac", "aes/", "rsa/", "cipher", "installerpackage", "frida", "integrity"),
        new Sig(Cat.SECURITY, 2, "sha-256", "sha256", "md5", "base64", "obfuscat", "keystore", "secretkey"),
        // ---- background work
        new Sig(Cat.BACKGROUND, 6, "landroid/app/service;", "landroid/content/broadcastreceiver;", "landroidx/work/",
            "workmanager", "jobservice", "firebasemessagingservice", "onmessagereceived", "startforeground", "foregroundservice"),
        new Sig(Cat.BACKGROUND, 4, "notificationmanager", "notificationcompat", "alarmmanager", "bootcompleted", "onstartcommand",
            "onreceive(", "notificationchannel"),
        // ---- ads / analytics
        new Sig(Cat.ADS, 8, "lcom/google/android/gms/ads", "admob", "firebaseanalytics", "lcom/google/firebase/analytics",
            "crashlytics", "appsflyer", "mixpanel", "amplitude", "unityads", "applovin", "ironsource", "vungle", "chartboost",
            "facebook/appevents", "lio/sentry"),
        new Sig(Cat.ADS, 4, "analytics", "telemetry", "logevent", "interstitial", "rewardedad", "adview", "adtracking"),
    };

    /** Package prefixes that mean "bundled library, not the app's own code". */
    private static final String[] LIB_PREFIXES = {
        "android/", "androidx/", "kotlin/", "kotlinx/", "java/", "javax/", "dalvik/", "okhttp3/", "okio/", "retrofit2/",
        "com/google/", "com/squareup/", "com/android/", "com/facebook/", "com/airbnb/", "com/bumptech/", "com/fasterxml/",
        "com/hierynomus/", "com/rapid7/", "com/thegrizzlylabs/", "com/jcraft/", "com/github/", "com/appsflyer/",
        "com/adjust/", "com/unity3d/", "com/applovin/", "com/ironsource/", "com/mixpanel/", "com/amplitude/",
        "org/bouncycastle/", "org/apache/", "org/jetbrains/", "org/intellij/", "org/slf4j/", "org/json/", "org/conscrypt/",
        "org/greenrobot/", "org/chromium/", "org/checkerframework/", "org/threeten/", "org/joda/", "org/yaml/",
        "io/reactivex/", "io/grpc/", "io/ktor/", "io/netty/", "io/sentry/", "io/realm/", "io/coil", "coil/", "coil3/",
        "dagger/", "dev/chrisbanes/", "net/sf/", "net/i2p/", "net/schmizz/", "j$/", "bo/",
    };

    private static final Automaton AUTO = buildAutomaton();

    // ---------------------------------------------------------------- scanning

    /**
     * Sorts every file under {@code root}. Runs on several threads; {@code cancelled} is checked often.
     *
     * @throws IOException when cancelled or the folder cannot be read
     */
    @NonNull
    static Report build(@NonNull File root, @Nullable Progress progress, @NonNull AtomicBoolean cancelled) throws IOException {
        if (!root.isDirectory()) throw new IOException("No decompiled output found.");
        final File canon = root.getCanonicalFile();
        final List<File> files = new ArrayList<>();
        walk(canon, files, 0, cancelled);
        if (cancelled.get()) throw new IOException("Cancelled");
        final String appPkg = readPackage(canon);
        final String prefix = canon.getPath() + File.separator;

        final Entry[] out = new Entry[files.size()];
        final AtomicInteger done = new AtomicInteger();
        final int total = files.size();
        int threads = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors()));
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> fs = new ArrayList<>();
            final int chunk = 64;
            for (int start = 0; start < total; start += chunk) {
                final int from = start;
                final int to = Math.min(total, start + chunk);
                fs.add(pool.submit(new Runnable() {
                    @Override
                    public void run() {
                        int[] pc = new int[AUTO.patternCount];
                        int[] cc = new int[AUTO.patternCount];
                        byte[] buf = new byte[MAX_READ];
                        for (int i = from; i < to; i++) {
                            if (cancelled.get()) return;
                            File f = files.get(i);
                            String rel = f.getPath().substring(prefix.length()).replace(File.separatorChar, '/');
                            out[i] = classify(f, rel, appPkg, pc, cc, buf);
                            int d = done.incrementAndGet();
                            if (progress != null && (d % 200 == 0 || d == total)) progress.onProgress(d, total);
                        }
                    }
                }));
            }
            for (Future<?> f : fs) {
                try {
                    f.get();
                } catch (Exception e) {
                    throw new IOException(e.getMessage() == null ? e.toString() : e.getMessage());
                }
            }
        } finally {
            pool.shutdownNow();
        }
        if (cancelled.get()) throw new IOException("Cancelled");

        List<Entry> list = new ArrayList<>(total);
        for (Entry e : out) if (e != null) list.add(e);
        Collections.sort(list, new Comparator<Entry>() {
            @Override
            public int compare(Entry a, Entry b) {
                return a.rel.compareTo(b.rel);
            }
        });
        Report r = new Report(list);
        r.appPackage = appPkg;
        r.obfuscated = looksObfuscated(list);
        return r;
    }

    private static void walk(File dir, List<File> out, int depth, AtomicBoolean cancelled) {
        File[] kids = dir.listFiles();
        if (kids == null || depth > 60 || cancelled.get()) return;
        for (File k : kids) {
            String n = k.getName();
            if (depth == 0 && n.equals(DIR)) continue; // our own report is not part of the output
            if (isSymlink(k)) continue;
            if (k.isDirectory()) walk(k, out, depth + 1, cancelled);
            else if (k.isFile()) out.add(k);
        }
    }

    private static boolean isSymlink(File f) {
        try {
            File p = f.getParentFile();
            return p != null && !f.getCanonicalPath().equals(new File(p.getCanonicalFile(), f.getName()).getPath());
        } catch (IOException e) {
            return true;
        }
    }

    /** The app's own package, read from the first AndroidManifest.xml that still has readable text. */
    @NonNull
    private static String readPackage(@NonNull File root) {
        String[] candidates = {"apktool/AndroidManifest.xml", "jadx/resources/AndroidManifest.xml"};
        for (String c : candidates) {
            File f = new File(root, c);
            if (!f.isFile()) continue;
            try (InputStream in = new FileInputStream(f)) {
                byte[] b = new byte[8192];
                int n = in.read(b);
                if (n <= 0) continue;
                String s = new String(b, 0, n, "UTF-8");
                int i = s.indexOf("package=\"");
                if (i < 0) continue;
                int j = s.indexOf('"', i + 9);
                if (j > i) return s.substring(i + 9, j).replace('.', '/');
            } catch (IOException ignored) {
                // try the next one
            }
        }
        return "";
    }

    private static boolean looksObfuscated(List<Entry> list) {
        int code = 0, shortName = 0;
        for (Entry e : list) {
            if (!e.isCode()) continue;
            code++;
            String n = e.name();
            int dot = n.indexOf('.');
            if (dot >= 1 && dot <= 3) shortName++;
        }
        return code > 50 && shortName * 100 / code >= 40;
    }

    // ---------------------------------------------------------- classification

    @NonNull
    private static Entry classify(@NonNull File f, @NonNull String rel, @NonNull String appPkg, @NonNull int[] pc,
                                  @NonNull int[] cc, @NonNull byte[] buf) {
        Entry e = new Entry(rel, f.length());
        String lower = rel.toLowerCase(Locale.US);
        int slash = lower.indexOf('/');
        String tool = slash < 0 ? "" : lower.substring(0, slash);
        String inner = slash < 0 ? lower : lower.substring(slash + 1);

        if (tool.equals("radare2") || tool.equals("triage") || tool.equals("native") || tool.equals("ghidra")) {
            return fixed(e, Cat.TOOLINFO);
        }
        if (inner.equals("androidmanifest.xml") || inner.equals("apktool.yml") || inner.equals("resources/androidmanifest.xml")) {
            return fixed(e, Cat.MANIFEST);
        }

        // Resources: apktool keeps them in res/, jadx in resources/res/.
        String res = null;
        if (inner.startsWith("res/")) res = inner.substring(4);
        else if (inner.startsWith("resources/res/")) res = inner.substring(14);
        if (res != null) {
            int s = res.indexOf('/');
            String dir = s < 0 ? res : res.substring(0, s);
            int dash = dir.indexOf('-');
            if (dash > 0) dir = dir.substring(0, dash);
            switch (dir) {
                case "layout": case "menu": case "navigation": case "anim": case "animator": case "transition":
                case "interpolator":
                    return fixed(e, Cat.UI_LAYOUTS);
                case "values": case "color":
                    return fixed(e, Cat.UI_TEXT);
                case "drawable": case "mipmap": case "font": case "raw":
                    return fixed(e, Cat.UI_IMAGES);
                case "xml":
                    return fixed(e, Cat.MANIFEST);
                default:
                    return fixed(e, Cat.ASSETS);
            }
        }

        boolean smali = lower.endsWith(".smali");
        boolean java = lower.endsWith(".java") || lower.endsWith(".kt");
        if (smali || java) {
            String cls = classPath(inner);
            e.twinKey = twinKey(cls);
            String base = cls.substring(cls.lastIndexOf('/') + 1);
            if (base.equals("R.java") || base.equals("R.smali") || base.startsWith("R$")) return fixed(e, Cat.ASSETS); // id tables
            if (base.startsWith("BuildConfig.")) return fixed(e, Cat.MANIFEST);
            if (isLibrary(cls, appPkg)) return fixed(e, Cat.LIBRARY);
            return scoreCode(f, rel, e, pc, cc, buf);
        }

        if (inner.startsWith("assets/")) {
            if (lower.endsWith(".html") || lower.endsWith(".htm") || lower.endsWith(".css")) return fixed(e, Cat.UI_LAYOUTS);
            if (lower.endsWith(".js")) return fixed(e, Cat.APP_LOGIC);
        }
        return fixed(e, Cat.ASSETS);
    }

    private static Entry fixed(Entry e, Cat c) {
        e.primary = c;
        e.cats.add(c);
        return e;
    }

    /** {@code smali_classes2/com/x/Y$1.smali} → {@code com/x/Y$1.smali}; jadx {@code sources/defpackage/a.java} → {@code a.java}. */
    @NonNull
    private static String classPath(@NonNull String inner) {
        int s = inner.indexOf('/');
        String first = s < 0 ? inner : inner.substring(0, s);
        String p = s < 0 ? inner : inner.substring(s + 1);
        if (first.startsWith("smali") || first.equals("sources")) {
            if (p.startsWith("defpackage/")) p = p.substring(11);
            return p;
        }
        return inner;
    }

    /** Pairs {@code Foo.java} with {@code Foo.smali} and {@code Foo$Bar.smali}. */
    @NonNull
    private static String twinKey(@NonNull String cls) {
        int dot = cls.lastIndexOf('.');
        String noExt = dot < 0 ? cls : cls.substring(0, dot);
        int d = noExt.indexOf('$', noExt.lastIndexOf('/') + 1);
        if (d > 0) noExt = noExt.substring(0, d);
        return noExt;
    }

    private static boolean isLibrary(@NonNull String cls, @NonNull String appPkg) {
        if (!appPkg.isEmpty() && cls.startsWith(appPkg + "/")) return false;
        if (cls.indexOf('/') < 0) return false; // default package: obfuscated app code (R8 flattens libraries too)
        for (String p : LIB_PREFIXES) if (cls.startsWith(p)) return true;
        return false;
    }

    @NonNull
    private static Entry scoreCode(@NonNull File f, @NonNull String rel, @NonNull Entry e, @NonNull int[] pc,
                                   @NonNull int[] cc, @NonNull byte[] buf) {
        Arrays.fill(pc, 0);
        Arrays.fill(cc, 0);
        AUTO.scan(rel.toLowerCase(Locale.US), pc);
        int n = 0;
        try (InputStream in = new FileInputStream(f)) {
            int r;
            while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
        } catch (IOException ignored) {
            // unreadable: only the path counts
        }
        AUTO.scan(buf, n, cc);

        int[] score = new int[Cat.values().length];
        StringBuilder[] why = new StringBuilder[score.length];
        for (int i = 0; i < AUTO.patternCount; i++) {
            Sig s = SIGS[AUTO.sigOf[i]];
            int inCode = s.pathOnly ? 0 : Math.min(3, cc[i]);
            int inPath = pc[i] > 0 ? 2 : 0; // a name like LoginActivity is a strong hint
            if (inCode + inPath == 0) continue;
            int c = s.cat.ordinal();
            score[c] += s.weight * (inCode + inPath);
            if (why[c] == null) why[c] = new StringBuilder();
            if (why[c].length() < 60 && why[c].indexOf(AUTO.words[i]) < 0) {
                if (why[c].length() > 0) why[c].append(", ");
                why[c].append(AUTO.words[i]);
            }
        }
        int best = -1, bestScore = 0;
        for (Cat c : Cat.values()) {
            if (c.group != Group.UI && c.group != Group.LOGIC) continue;
            int sc = score[c.ordinal()];
            if (sc >= THRESHOLD) e.cats.add(c);
            if (sc > bestScore) {
                bestScore = sc;
                best = c.ordinal();
            }
        }
        if (best < 0 || bestScore < THRESHOLD) {
            e.cats.add(Cat.APP_LOGIC);
            e.primary = Cat.APP_LOGIC;
            e.score = bestScore;
            if (best >= 0 && why[best] != null) e.why = why[best].toString();
        } else {
            e.primary = Cat.values()[best];
            e.score = bestScore;
            StringBuilder w = new StringBuilder();
            if (why[best] != null) w.append(why[best]);
            for (Cat c : e.cats) {
                StringBuilder one = why[c.ordinal()];
                if (c == e.primary || one == null) continue;
                if (w.length() > 0) w.append(" | ");
                w.append(c.label).append(": ").append(one);
            }
            e.why = w.toString();
        }
        return e;
    }

    // ------------------------------------------------------------ Aho-Corasick

    /** Finds every needle in one pass over the text, ignoring case. ASCII only; other characters reset the match. */
    private static final class Automaton {
        int patternCount;
        int[] sigOf;
        String[] words;
        int[][] next;
        int[] fail;
        int[][] out;

        void scan(@NonNull String s, @NonNull int[] counts) {
            int st = 0;
            for (int i = 0; i < s.length(); i++) {
                st = step(st, s.charAt(i));
                if (out[st] != null) for (int p : out[st]) counts[p]++;
            }
        }

        void scan(@NonNull byte[] b, int len, @NonNull int[] counts) {
            int st = 0;
            for (int i = 0; i < len; i++) {
                st = step(st, b[i] & 0xff);
                if (out[st] != null) for (int p : out[st]) counts[p]++;
            }
        }

        private int step(int st, int c) {
            if (c >= 128) return 0;
            if (c >= 'A' && c <= 'Z') c += 32;
            return next[st][c];
        }
    }

    private static Automaton buildAutomaton() {
        List<String> words = new ArrayList<>();
        List<Integer> sigIdx = new ArrayList<>();
        for (int i = 0; i < SIGS.length; i++) {
            for (String w : SIGS[i].needles) {
                words.add(w);
                sigIdx.add(i);
            }
        }
        int nodesMax = 1;
        for (String w : words) nodesMax += w.length();
        int[][] go = new int[nodesMax][128];
        for (int[] row : go) Arrays.fill(row, -1);
        List<List<Integer>> outs = new ArrayList<>();
        for (int i = 0; i < nodesMax; i++) outs.add(null);
        int nodes = 1;
        for (int p = 0; p < words.size(); p++) {
            int st = 0;
            for (char ch : words.get(p).toCharArray()) {
                if (go[st][ch] < 0) go[st][ch] = nodes++;
                st = go[st][ch];
            }
            if (outs.get(st) == null) outs.set(st, new ArrayList<Integer>());
            outs.get(st).add(p);
        }
        int[] fail = new int[nodes];
        ArrayDeque<Integer> q = new ArrayDeque<>();
        for (int c = 0; c < 128; c++) {
            if (go[0][c] < 0) go[0][c] = 0;
            else q.add(go[0][c]);
        }
        while (!q.isEmpty()) {
            int u = q.poll();
            for (int c = 0; c < 128; c++) {
                int v = go[u][c];
                if (v < 0) {
                    go[u][c] = go[fail[u]][c];
                } else {
                    fail[v] = go[fail[u]][c];
                    List<Integer> fo = outs.get(fail[v]);
                    if (fo != null) {
                        if (outs.get(v) == null) outs.set(v, new ArrayList<Integer>());
                        outs.get(v).addAll(fo);
                    }
                    q.add(v);
                }
            }
        }
        Automaton a = new Automaton();
        a.patternCount = words.size();
        a.words = words.toArray(new String[0]);
        a.sigOf = new int[words.size()];
        for (int i = 0; i < a.sigOf.length; i++) a.sigOf[i] = sigIdx.get(i);
        a.next = Arrays.copyOf(go, nodes);
        a.fail = fail;
        a.out = new int[nodes][];
        for (int i = 0; i < nodes; i++) {
            List<Integer> l = outs.get(i);
            if (l == null) continue;
            a.out[i] = new int[l.size()];
            for (int k = 0; k < l.size(); k++) a.out[i][k] = l.get(k);
        }
        return a;
    }

    // ----------------------------------------------------------------- saving

    /** Writes {@code _report/report.md} and {@code _report/files.tsv} (open the second in any spreadsheet). */
    static void save(@NonNull File root, @NonNull Report r, @NonNull String inputName) throws IOException {
        File dir = new File(root, DIR);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create " + dir);
        try (BufferedWriter w = writer(new File(dir, TSV))) {
            w.write("#pkg\t" + r.appPackage + "\t" + (r.obfuscated ? "obfuscated" : "") + "\n");
            w.write("path\tsize\tmain\tall categories\tscore\ttwin\twhy\n");
            for (Entry e : r.entries) {
                StringBuilder cats = new StringBuilder();
                for (Cat c : e.cats) cats.append(cats.length() == 0 ? "" : ",").append(c.name());
                w.write(clean(e.rel) + "\t" + e.size + "\t" + e.primary.name() + "\t" + cats + "\t" + e.score + "\t"
                    + (e.twinKey == null ? "" : clean(e.twinKey)) + "\t" + clean(e.why) + "\n");
            }
        }
        try (BufferedWriter w = writer(new File(dir, MD))) {
            w.write(markdown(r, inputName));
        }
    }

    private static String clean(String s) {
        return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    private static BufferedWriter writer(File f) throws IOException {
        return new BufferedWriter(new OutputStreamWriter(new FileOutputStream(f), "UTF-8"));
    }

    /** Whether a saved report exists and is newer than every tool folder (so nothing was re-decompiled since). */
    static boolean isFresh(@NonNull File root) {
        File tsv = new File(new File(root, DIR), TSV);
        if (!tsv.isFile()) return false;
        File[] tools = root.listFiles();
        if (tools == null) return false;
        for (File t : tools) {
            if (t.getName().equals(DIR)) continue;
            if (t.lastModified() > tsv.lastModified()) return false;
        }
        return true;
    }

    /** Reads a report saved by {@link #save}; null when it is missing or unreadable. */
    @Nullable
    static Report load(@NonNull File root) {
        File tsv = new File(new File(root, DIR), TSV);
        if (!tsv.isFile()) return null;
        List<Entry> list = new ArrayList<>();
        String pkg = "";
        boolean obf = false;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(tsv), "UTF-8"))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("#pkg\t")) {
                    String[] p = line.split("\t", -1);
                    pkg = p.length > 1 ? p[1] : "";
                    obf = p.length > 2 && p[2].equals("obfuscated");
                    continue;
                }
                if (line.startsWith("path\t")) continue;
                String[] p = line.split("\t", -1);
                if (p.length < 7) continue;
                File f = new File(root, p[0]);
                if (!f.isFile()) continue; // deleted or edited away since the report was made
                Entry e = new Entry(p[0], Long.parseLong(p[1]));
                e.primary = Cat.byId(p[2]);
                for (String c : p[3].split(",")) if (!c.isEmpty()) e.cats.add(Cat.byId(c));
                if (e.cats.isEmpty()) e.cats.add(e.primary);
                e.score = Integer.parseInt(p[4]);
                e.twinKey = p[5].isEmpty() ? null : p[5];
                e.why = p[6];
                list.add(e);
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
        if (list.isEmpty()) return null;
        Report rep = new Report(list);
        rep.appPackage = pkg;
        rep.obfuscated = obf;
        return rep;
    }

    // --------------------------------------------------------------- markdown

    @NonNull
    static String markdown(@NonNull Report r, @NonNull String inputName) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Decompile report: ").append(inputName).append("\n\n");
        sb.append(r.entries.size()).append(" files, ").append(size(r.totalBytes));
        if (!r.appPackage.isEmpty()) sb.append(", package `").append(r.appPackage.replace('/', '.')).append('`');
        sb.append(".\n\n");
        if (r.obfuscated) {
            sb.append("> The class names are obfuscated (a.b.c style), so files are sorted by what their code does, "
                + "not by their names. Check the \"why\" column before trusting a single file.\n\n");
        }
        sb.append("A file can appear under more than one heading: LoginActivity is both a screen and login code.\n\n");
        sb.append("**To edit and rebuild, work on the `apktool` copy (smali and res). The `jadx` Java is for reading; ")
            .append("it cannot be rebuilt into an APK.** Use the same class name to find a file's twin in the other tool.\n\n");
        Group last = null;
        for (Cat c : Cat.values()) {
            List<Entry> l = r.byCat.get(c);
            if (l.isEmpty()) continue;
            if (c.group != last) {
                sb.append("\n## ").append(c.group.label).append("\n\n");
                last = c.group;
            }
            sb.append("### ").append(c.label).append(" (").append(l.size()).append(" files, ").append(size(r.bytes(l)))
                .append(")\n\n_").append(c.hint).append("_\n\n");
            int shown = 0;
            for (Entry e : l) {
                if (shown++ >= 25) break;
                sb.append("- `").append(e.rel).append("` (").append(size(e.size)).append(')');
                if (!e.why.isEmpty()) sb.append(" - ").append(e.why);
                sb.append('\n');
            }
            if (l.size() > 25) sb.append("- ... and ").append(l.size() - 25).append(" more. All of them are in files.tsv.\n");
            sb.append('\n');
        }
        return sb.toString();
    }

    static String size(long bytes) {
        if (bytes >= 1L << 30) return String.format(Locale.US, "%.2f GB", bytes / 1073741824.0);
        if (bytes >= 1L << 20) return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
        if (bytes >= 1L << 10) return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
        return bytes + " B";
    }

    // ------------------------------------------------------------ text search

    /**
     * Files of {@code candidates} whose text contains {@code needle} (case-insensitive). Reads each file's first
     * {@code MAX_READ * 4} bytes only, so a search stays fast on a phone.
     */
    @NonNull
    static List<Entry> search(@NonNull File root, @NonNull List<Entry> candidates, @NonNull String needle,
                              @NonNull AtomicBoolean cancelled) {
        final byte[] pat = needle.toLowerCase(Locale.US).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        List<Entry> hits = new ArrayList<>();
        if (pat.length == 0) return hits;
        byte[] buf = new byte[MAX_READ * 4];
        for (Entry e : candidates) {
            if (cancelled.get()) break;
            if (e.rel.toLowerCase(Locale.US).contains(needle.toLowerCase(Locale.US))) {
                hits.add(e);
                continue;
            }
            int n = 0;
            try (InputStream in = new FileInputStream(new File(root, e.rel))) {
                int r;
                while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
            } catch (IOException ex) {
                continue;
            }
            if (indexOfIgnoreCase(buf, n, pat) >= 0) hits.add(e);
        }
        return hits;
    }

    private static int indexOfIgnoreCase(byte[] hay, int len, byte[] pat) {
        outer:
        for (int i = 0; i + pat.length <= len; i++) {
            for (int k = 0; k < pat.length; k++) {
                int c = hay[i + k];
                if (c >= 'A' && c <= 'Z') c += 32;
                if (c != pat[k]) continue outer;
            }
            return i;
        }
        return -1;
    }

    /** Names in a stable order for the UI: the order of {@link Cat}. */
    @NonNull
    static Map<Group, List<Cat>> groups() {
        Map<Group, List<Cat>> m = new LinkedHashMap<>();
        for (Group g : Group.values()) m.put(g, new ArrayList<Cat>());
        for (Cat c : Cat.values()) m.get(c.group).add(c);
        return m;
    }
}
