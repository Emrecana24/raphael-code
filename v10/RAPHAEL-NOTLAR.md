# RAPHAEL v10 — AI için Notlar

Bu dosya, Raphael v10 projesiyle çalışacak bir AI asistanı (veya geliştirici) için kısa bir el kitabıdır.

## 1. Proje Durumu

- Proje **çalışır durumda**: kaynak kod, derleme, sunucu, Codespaces entegrasyonu tamam.
- Son derleme: `bash build.sh` → `Raphael.apk`, imza SHA-256 sabit (`4edc763d...28229ae`).
- Test edilen akışlar:
  - Gemini / AI Studio / DeepSeek sohbet (WebView + `assets/js/*.js` sürücüleri)
  - **Raphael Code**: cihazdaki `raphael/` klasöründe `@tree/@read/@write/@patch/...`
  - **Codespaces MCP**: uzak `/workspaces/<repo>`, `@sh`, `@read`, `@write` (port 7788 HTTP sunucusu)
  - **Harici MCP (v10'da YENİ)**: port 7789 üzerinden `/mcp/t/<token>` endpoint'i; `CsMcpClient.java` istemcisi, `mcp_server.py` sunucusu, `mcpctl.sh` kontrol script'i. Token: `sha256(seed + ":mcp:" + csName)[:32]`.
  - Kod modu izinleri: **Güvenli → Özgür (8 tur) → Tam Otonom**
- **Dokunulmaması gerekenler:**
  - `app/raphael-signing.jks` — imza anahtarı. Kaybolursa yeni APK eski APK'nın üstüne güncelleme olarak kurulamaz.
  - `.raphael/*` ve `app/src/main/assets/server/*` — **aynı dosyaların iki kopyası**. Birini değiştirirsen diğerini de değiştir.

## 2. APK Derleme

### 2.1 Tek komut (her şeyi yapar — önerilen)

```bash
bash build.sh
````

Bu komut sırayla:

1. JDK 17 yoksa kurar (`apt-get install openjdk-17-jdk-headless`).
2. Android SDK komut satırı araçlarını indirir, `platforms;android-34` + `build-tools;34.0.0` kurar.
3. Gradle 8.4 indirir.
4. `./gradlew --no-daemon assembleDebug` çalıştırır.
5. `Raphael.apk` üretir ve imza SHA-256'yı yazdırır.
6. Tüm log `build.log`'a yazılır.

### 2.2 Araçlar zaten kuruluysa — hızlı yol

Bir Codespace'te daha önce `build.sh` çalıştırıldıysa JDK 17, Android SDK 34 ve Gradle 8.4 zaten yerindedir. Bu durumda sadece APK derlemek için:

```bash
if [ -x "$HOME/android-sdk/cmdline-tools/latest/bin/sdkmanager" ] \
   && [ -x "$HOME/gradle-8.4/bin/gradle" ] \
   && java -version 2>&1 | grep -q '17\.'; then
  export ANDROID_HOME="$HOME/android-sdk" ANDROID_SDK_ROOT="$HOME/android-sdk"
  echo "sdk.dir=$ANDROID_HOME" > local.properties
  "$HOME/gradle-8.4/bin/gradle" --no-daemon -q assembleDebug \
    && cp app/build/outputs/apk/debug/app-debug.apk Raphael.apk \
    && echo "BUILD OK: $PWD/Raphael.apk"
else
  bash build.sh
fi
```

### 2.3 Güncelleme olarak kurulması

- `versionCode` her derlemede `System.currentTimeMillis()/60000` ile otomatik artar (dakika başına 1).
- Aynı `app/raphael-signing.jks` ile imzalandığı sürece yeni APK, eski APK'nın **üstüne güncelleme** olarak kurulur; girişler/sohbetler silinmez.
- JKS kaybolursa: tek seferlik "kaldır + yeniden kur" gerekir.

## 3. Bu Zip'in İçeriği

`raphael-v10-source.zip` şunları içerir:

- Kök: `build.gradle`, `settings.gradle`, `gradle.properties`, `build.sh`, `gradlew`, `gradlew.bat`, `.gitignore`, `README.md`, `RAPHAEL-NOTLAR.md`
- `.devcontainer/devcontainer.json` (port 7788 + 7789)
- `gradle/wrapper/gradle-wrapper.jar` + `.properties`
- `app/`: `build.gradle`, `AndroidManifest.xml`, `raphael-signing.jks` (imza anahtarı), `src/main/{java,assets,res}`
- `.raphael/*` (Codespaces sunucusu; `app/src/main/assets/server/*` ile aynı) — **v10'da `mcp_server.py` + `mcpctl.sh` dahil**
- `v10/raphael-v10-full-source.txt` (tüm metin kaynaklar tek dosyada, AI için)
- `v10/RAPHAEL-NOTLAR.md` (bu dosya)
- `v10/server/` (Codespaces'e kurulan sunucu dosyaları ayrıca)

**Dahil edilmeyenler:**

- `Raphael.apk`, `app/build/**`, `build.log` — derleme çıktıları
- `.gradle/`, `.git/` — önbellek / geçmiş
- `local.properties` — makineye özel SDK yolu (build.sh yeniden üretir)
- `__pycache__/` — Python derleme artıkları

## 4. v10'da Yeni: Harici MCP Sunucusu

- **Port:** 7789 (`CsGhApi.java` ve `devcontainer.json` forward eder)
- **Endpoint:** `https://<cs>-7789.app.github.dev/mcp/t/<token>`
- **Token:** `CsCrypto.deriveMcpToken(seed, csName)` = `sha256(seed + ":mcp:" + csName)[:32]`
- **Dosyalar:** `.raphael/mcp_server.py`, `.raphael/mcpctl.sh`, `app/src/main/assets/server/mcp_server.py`, `app/src/main/assets/server/mcpctl.sh`
- **İstemci:** `CsMcpClient.java` (durum testi, başlat/durdur, kopyala)
- **Profil:** `CsProfiles.Machine` modeline `mcpUrl`, `mcpCfUrl`, `mcpToken` alanları eklendi
- **Kurulum:** `.raphael/boot.py` → `~/.raphael-mcp/mcp.key` üretir; `.raphael/install.sh` → `~/.raphael-mcp/` kurar ve otomatik başlatır

## 5. Hızlı Referans

| İş | Komut |
| --- | --- |
| Tam derleme (her şeyi kur) | `bash build.sh` |
| Hızlı derleme (araçlar kuruluysa) | `$HOME/gradle-8.4/bin/gradle --no-daemon -q assembleDebug` |
| Çıktı | `app/build/outputs/apk/debug/app-debug.apk` |
| Kopya | `cp app/build/outputs/apk/debug/app-debug.apk Raphael.apk` |
| İmza doğrula | `$ANDROID_HOME/build-tools/34.0.0/apksigner verify --print-certs Raphael.apk` |
| Log | `build.log` |

## 6. Kaynak Haritası

- Tüm metin kaynaklar tek dosyada: `v10/raphael-v10-full-source.txt`
- Çalıştırılabilir hali (JKS dahil): `v10/raphael-v10-source.zip`
- Codespaces sunucu dosyaları: `v10/server/`

---

**Son söz:** Proje bu haliyle iyi çalışıyor. AI asistanı olarak bu projede değişiklik yapacaksan önce `v10/raphael-v10-full-source.txt`'yi oku, sonra ilgili dosyayı `@read` ile doğrula, sonra `@patch` ile değiştir.
