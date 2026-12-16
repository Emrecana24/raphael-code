# RAPHAEL v1 — AI için Notlar

Bu dosya, Raphael v1 projesiyle çalışacak bir AI asistanı (veya geliştirici) için kısa bir el kitabıdır. Proje durumu, derleme talimatları, bu zip'in içeriği ve önerilen iyileştirmeler.

## 1. Proje Durumu

- Proje **çalışır durumda**: kaynak kod, derleme, sunucu, Codespaces entegrasyonu tamam.
- Son derleme: `bash build.sh` → `Raphael.apk` (~345 KB), imza SHA-256 sabit (`4edc763d...28229ae`).
- Test edilen akışlar:
  - Gemini / AI Studio / DeepSeek sohbet (WebView + `assets/js/*.js` sürücüleri)
  - **Raphael Code**: cihazdaki `raphael/` klasöründe `@tree/@read/@write/@patch/...`
  - **Codespaces MCP**: uzak `/workspaces/<repo>`, `@sh`, `@read`, `@write` (port 7788 HTTP sunucusu)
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
if [ -x "$HOME/android-sdk/cmdline-tools/latest/bin/sdkmanager" ] \\
   && [ -x "$HOME/gradle-8.4/bin/gradle" ] \\
   && java -version 2>&1 | grep -q '17\\.'; then
  export ANDROID_HOME="$HOME/android-sdk" ANDROID_SDK_ROOT="$HOME/android-sdk"
  echo "sdk.dir=$ANDROID_HOME" > local.properties
  "$HOME/gradle-8.4/bin/gradle" --no-daemon -q assembleDebug \\
    && cp app/build/outputs/apk/debug/app-debug.apk Raphael.apk \\
    && echo "BUILD OK: $PWD/Raphael.apk"
else
  bash build.sh
fi
```

Bu blok, araçları **algılar**; kuruluysa doğrudan derler, değilse `build.sh`'a devreder.

### 2.3 Tek satır (kopyala-yapıştır)

```bash
[ -x "$HOME/android-sdk/cmdline-tools/latest/bin/sdkmanager" ] && [ -x "$HOME/gradle-8.4/bin/gradle" ] && java -version 2>&1 | grep -q '17\\.' && { export ANDROID_HOME="$HOME/android-sdk" ANDROID_SDK_ROOT="$HOME/android-sdk"; echo "sdk.dir=$ANDROID_HOME" > local.properties; "$HOME/gradle-8.4/bin/gradle" --no-daemon -q assembleDebug && cp app/build/outputs/apk/debug/app-debug.apk Raphael.apk && echo "BUILD OK: $PWD/Raphael.apk"; } || bash build.sh
```

### 2.4 Güncelleme olarak kurulması

- `versionCode` her derlemede `System.currentTimeMillis()/60000` ile otomatik artar (dakika başına 1).
- Aynı `app/raphael-signing.jks` ile imzalandığı sürece yeni APK, eski APK'nın **üstüne güncelleme** olarak kurulur; girişler/sohbetler silinmez.
- JKS kaybolursa: tek seferlik "kaldır + yeniden kur" gerekir. Bu yüzden JKS'yi ayrıca yedekle.

## 3. Bu Zip'in İçeriği

`raphael-v1-source.zip` şunları içerir:

- Kök: `build.gradle`, `settings.gradle`, `gradle.properties`, `build.sh`, `gradlew`, `gradlew.bat`, `.gitignore`, `README.md`
- `.devcontainer/devcontainer.json`
- `app/`: `build.gradle`, `AndroidManifest.xml`, `raphael-signing.jks` (imza anahtarı), `src/main/{java,assets,res}`
- `.raphael/*` (Codespaces sunucusu; `app/src/main/assets/server/*` ile aynı)
- `gradle/wrapper/gradle-wrapper.properties`
- `v1/raphael-v1-full-source.txt` (tüm metin kaynaklar tek dosyada, AI için)
- `v1/RAPHAEL-NOTLAR.md` (bu dosya)

**Dahil edilmeyenler:**

- `Raphael.apk`, `app/build/**`, `build.log` — derleme çıktıları
- `.gradle/`, `.git/` — önbellek / geçmiş
- `local.properties` — makineye özel SDK yolu (build.sh yeniden üretir)

## 4. Önerilen İyileştirmeler (opsiyonel)

Aşağıdakiler mevcut kodu **bozmaz**; sadece ileride rahatlık sağlar.

### 4.1 İmza anahtarının base64 yedeği

`app/raphael-signing.jks` binary olduğu için kolay kaybolur. Bir kereye mahsus:

```bash
base64 -w0 app/raphael-signing.jks > app/raphael-signing.jks.b64
```

Bu `.b64` dosyasını güvenli bir yerde sakla; kaybedersen:

```bash
base64 -d app/raphael-signing.jks.b64 > app/raphael-signing.jks
```

### 4.2 `versionCode` çakışmasını önle

Şu an aynı dakika içinde iki derleme aynı `versionCode`'u üretir. `app/build.gradle` içinde şu satırları:

```groovy
def vcode = System.currentTimeMillis().intdiv(60000L).intValue()
```

şu blokla değiştir:

```groovy
def vcodeFile = rootProject.file('.vcode')
def prev = vcodeFile.exists() ? vcodeFile.text.trim().toInteger() : 0
def vcode = Math.max(System.currentTimeMillis().intdiv(60000L).intValue(), prev + 1)
vcodeFile.text = vcode.toString()
```

Bu, her derlemede en az 1 artışı garanti eder.

### 4.3 `.raphael/*` ile `assets/server/*` senkronu

İki kopya var; biri güncellenip diğeri unutulabilir. `build.sh`'a küçük bir uyarı ekle:

```bash
for fn in server.py csctl.sh boot.py gist_sync.py install.sh; do
  if ! cmp -s ".raphael/$fn" "app/src/main/assets/server/$fn"; then
    echo ">> UYARI: .raphael/$fn ile assets/server/$fn farkli; senkronla"
  fi
done
```

### 4.4 `CsMachinesUi` NPE riski

`CsMachinesUi.showMachineConfirm` ve `showMissingServerDialog` içinde `parentD.dismiss()` bazı akışlarda `parentD` null olabilir. Güvenli hale getirmek için:

```java
if (parentD != null && parentD.isShowing()) parentD.dismiss();
```

### 4.5 `MainActivity` parçalanması (büyük iş, acil değil)

1752 satır. `buildUi`, `buildTopBar`, `buildDrawer`, `buildInputCard`, `renderChat`, `userView`, `aiView`, `startAiUi`, `showModelSheet`, `showSettings`, `pickFile`, `handleSlashInput`, `requestEnterCodeMode` gibi bloklar ayrı sınıflara (`UiBuilder`, `ChatRenderer`, `SettingsSheet`, `FilePicker`) taşınabilir. **Şimdilik gerek yok**; kod çalışıyor.

### 4.6 `README.md`'yi zenginleştir

Mevcut README kısa. Yukarıdaki 2.1–2.4'ü README'ye taşımak iyi olur.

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

- Tüm metin kaynaklar tek dosyada: `v1/raphael-v1-full-source.txt` (60 dosya, ~643 KB, 10.171 satır)
- Çalıştırılabilir hali (JKS dahil): `v1/raphael-v1-source.zip`

---

**Son söz:** Proje bu haliyle iyi çalışıyor. Yukarıdaki iyileştirmeler "olsa iyi olur" seviyesinde; hiçbiri zorunlu değil. AI asistanı olarak bu projede değişiklik yapacaksan önce `v1/raphael-v1-full-source.txt`'yi oku, sonra ilgili dosyayı `@read` ile doğrula, sonra `@patch` ile değiştir.
