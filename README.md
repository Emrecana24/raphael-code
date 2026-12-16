# Raphael v10

Android uygulaması (WebView tabanlı AI istemcisi + Kod modu + Codespaces MCP).

## Derleme (sıfır Codespace)
Zip'i repo köküne yükle, terminalde:

    Z=$(ls -t *.zip | head -1); (unzip -oq "$Z" 2>/dev/null || python3 -m zipfile -e "$Z" .) && rm -f "$Z" && bash build.sh

Çıktı: `Raphael.apk` (tam log: `build.log`).

## Güncelleme mantığı (giriş bilgileri silinmesin)
- APK her seferinde **aynı anahtarla** imzalanır: `app/raphael-signing.jks` (projeyle birlikte gelir). Bu dosyayı kaybetme / zip'te tut.
- `versionCode` her derlemede otomatik artar, yeni APK eskisinin üstüne **güncelleme** olarak kurulur.
- Eski (rastgele debug) anahtarla kurulu bir sürüm varsa ilk kurulumda bir kez kaldırıp yüklemek gerekir; sonra hep güncelleme olur.
  Eski anahtarı korumak için: eski Codespace'te `base64 -w0 ~/.android/debug.keystore` çıktısını al, yeni Codespace'te
  `echo '<çıktı>' | base64 -d > app/old-debug.keystore` yaptıktan sonra `bash build.sh` çalıştır.

## Codespaces bağlantısı (v10 tasarımı)
1. Uygulama repoya `.devcontainer/devcontainer.json` + `.raphael/*` (sunucu dosyaları, APK içinden) commit eder.
2. Her açılışta `postStartCommand` → `.raphael/install.sh` sunucuyu (port 7788) başlatır, token'ı `RPH_CS_BOOT` secret'ından türetir.
3. Telefon, PAT ile GitHub'dan tunnel bilgisini alır ve Tunnel API ile 7788'i **public** yapar (gh CLI mantığı), sonra `/health` ile doğrular.
4. Çalışan adres kaydedilir; Codespace kapanıp açılınca 2-3 adımlar kendiliğinden tekrarlanır.
5. Yedek: cloudflared hızlı tüneli + Gist (PAT'ın gist izni varsa).

PAT izinleri: `codespace`, `repo`, `gist`.

## İzin modları (Codespaces çubuğundaki düğme)
Güvenli (değiştiren komut onaylı) → Özgür (8 tur otomatik) → **Tam Otonom** (sınırsız tur, onay yok, web hatasında otomatik yeniden deneme).

## Okuma limitleri
`@read`: tek seferde 1000 satır (~120 KB). `@sh` çıktısı ~64 KB. Komut süresi varsayılan 10 dk (en fazla 60 dk).
