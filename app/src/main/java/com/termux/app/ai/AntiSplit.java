package com.termux.app.ai;

import androidx.annotation.NonNull;

/**
 * Anti-split: merges split APKs (an .xapk / .apks / .apkm bundle, or several .apk files picked together such as
 * base.apk + split_config.*.apk) into one installable APK with APKEditor, then zip-aligns and signs it.
 */
final class AntiSplit {

    private AntiSplit() { }

    /** $1 = folder holding the picked files, $2 = output APK path. Prints "OK <path>" on the last line when it worked. */
    static final String SCRIPT =
        ""
            + "set -u\n"
            + "IN=\"$1\"; OUT=\"$2\"\n"
            + "command -v java >/dev/null 2>&1 || { echo \"! Java is missing. Run: pkg install openjdk-17\"; exit 2; }\n"
            + "TOOLS=\"$HOME/.re/tools\"; AJ=\"$TOOLS/APKEditor-1.4.4.jar\"; SJ=\"$TOOLS/uber-apk-signer.jar\"\n"
            + "mkdir -p \"$TOOLS\" \"$(dirname \"$OUT\")\"\n"
            + "W=\"$(mktemp -d)\"; trap 'rm -rf \"$W\"' EXIT\n"
            + "fetch() { # url file sha256\n"
            + "  [ -s \"$2\" ] && return 0\n"
            + "  echo \"[antisplit] downloading $(basename \"$2\") (one time)\"\n"
            + "  curl -fL --retry 2 -o \"$2.part\" \"$1\" || { rm -f \"$2.part\"; echo \"! Could not download $(basename \"$2\") (check your connection).\"; return 1; }\n"
            + "  [ \"$(sha256sum \"$2.part\" | cut -d' ' -f1)\" = \"$3\" ] || { rm -f \"$2.part\"; echo \"! $(basename \"$2\") failed its checksum and was discarded.\"; return 1; }\n"
            + "  mv \"$2.part\" \"$2\"\n"
            + "}\n"
            + "fetch \"https://github.com/REAndroid/APKEditor/releases/download/V1.4.4/APKEditor-1.4.4.jar\" \"$AJ\" \"304170a35c80594cc6a6cb57398c46fdcf75f1ec463b41dea94cb374703d12d1\" || exit 3\n"
            + "fetch \"https://github.com/patrickfav/uber-apk-signer/releases/download/v1.3.0/uber-apk-signer-1.3.0.jar\" \"$SJ\" \"" + RebuildActivity.SIGNER_SHA256 + "\" || exit 3\n"
            + "\n"
            + "mkdir -p \"$W/in\"; n=0\n"
            + "for f in \"$IN\"/*; do\n"
            + "  [ -f \"$f\" ] || continue\n"
            + "  b=\"$(basename \"$f\")\"\n"
            + "  n=$((n+1))\n"
            + "  case \"$(echo \"$b\" | tr 'A-Z' 'a-z')\" in\n"
            + "    *.xapk|*.apks|*.apkm|*.zip)\n"
            + "      mkdir -p \"$W/x$n\"\n"
            + "      if unzip -qo \"$f\" '*.apk' -d \"$W/x$n\" 2>/dev/null; then\n"
            + "        find \"$W/x$n\" -name '*.apk' -type f | while IFS= read -r a; do cp \"$a\" \"$W/in/x$n-$(basename \"$a\")\"; done\n"
            + "        echo \"[antisplit] $b: $(find \"$W/x$n\" -name '*.apk' -type f | wc -l) APK(s) inside\"\n"
            + "      else\n"
            + "        echo \"[antisplit] $b: no APKs inside, skipped\"\n"
            + "      fi ;;\n"
            + "    *.apk) cp \"$f\" \"$W/in/$n-$b\"; echo \"[antisplit] $b\" ;;\n"
            + "    *) echo \"[antisplit] $b: not an APK, skipped\" ;;\n"
            + "  esac\n"
            + "done\n"
            + "COUNT=\"$(find \"$W/in\" -name '*.apk' -type f | wc -l)\"\n"
            + "[ \"$COUNT\" -gt 0 ] || { echo \"! No APK files found in the selection.\"; exit 1; }\n"
            + "\n"
            + "if [ \"$COUNT\" -eq 1 ]; then\n"
            + "  echo \"[antisplit] only one APK, so there is nothing to merge: it is only re-signed\"\n"
            + "  cp \"$W/in/\"*.apk \"$W/merged.apk\"\n"
            + "else\n"
            + "  echo \"[1/3] merging $COUNT APKs into one\"\n"
            + "  java -jar \"$AJ\" m -i \"$W/in\" -o \"$W/merged.apk\" -clean-meta \\\n"
            + "    || { echo \"[antisplit] retrying without -clean-meta\"; rm -f \"$W/merged.apk\"; java -jar \"$AJ\" m -i \"$W/in\" -o \"$W/merged.apk\"; } \\\n"
            + "    || { echo \"! Merging failed. Read the errors above.\"; exit 1; }\n"
            + "fi\n"
            + "[ -s \"$W/merged.apk\" ] || { echo \"! No merged APK was produced.\"; exit 1; }\n"
            + "\n"
            + "echo \"[2/3] aligning\"\n"
            + "if command -v zipalign >/dev/null 2>&1; then\n"
            + "  zipalign -f -p 4 \"$W/merged.apk\" \"$W/aligned.apk\" || cp \"$W/merged.apk\" \"$W/aligned.apk\"\n"
            + "else\n"
            + "  cp \"$W/merged.apk\" \"$W/aligned.apk\"\n"
            + "fi\n"
            + "echo \"[3/3] signing\"\n"
            + "java -jar \"$SJ\" -a \"$W/aligned.apk\" --allowResign --skipZipAlign -o \"$W/signed\" || { echo \"! signing failed\"; exit 1; }\n"
            + "f=\"$(ls \"$W\"/signed/*.apk 2>/dev/null | head -1)\"\n"
            + "[ -n \"$f\" ] || { echo \"! no signed APK was produced\"; exit 1; }\n"
            + "mv -f \"$f\" \"$OUT\"\n"
            + "echo \"OK $OUT\"\n";

    /** Output name for a selection: the bundle's own name, else the first file that is not a split/config part. */
    @NonNull
    static String outputName(@NonNull java.util.List<java.io.File> picked) {
        java.io.File best = picked.get(0);
        for (java.io.File f : picked) {
            String n = f.getName().toLowerCase(java.util.Locale.US);
            if (!n.startsWith("split_") && !n.startsWith("config.") && !n.startsWith("base-")) {
                best = f;
                break;
            }
        }
        String n = DecompileTools.baseName(best);
        if (n.equalsIgnoreCase("base")) n = "merged";
        return n + "-merged.apk";
    }
}
