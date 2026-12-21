# Custody BFF · 0.15.0

Java 21 ve Spring Boot 3.5.16. İşlem ekranının tek HTTP giriş noktası bu servistir. UI dosyaları kardeş `custody-ui/dist` dizininden, uygulama kökünde sunulur. Servisi `custody-bff` çalışma dizininden başlatın. Normal başlangıçta kurumsal adaptör yoksa API 503 BFF_UNCONFIGURED döner.

```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk@21
mvn -o -B package
"$JAVA_HOME/bin/java" -jar target/custody-bff-0.15.0.jar
```

## Tarayıcı sözleşmesi

| İstek | Yetki | Gövde |
|---|---|---|
| GET /bff/operations/overview | risk | Yok |
| GET /bff/operations/desk | risk | Yok |
| GET /bff/operations/policy/{id} | risk | Yok, anlık Ripple Policy sorgusu |
| GET /bff/operations/history/{kind}/{page}/{q} | risk | Yok |
| GET /bff/operations/receipts/{key} | risk | Yok |
| POST /bff/wallets/{id}/reconciliation | risk | `{}`, yanıt id, current ve enabled |
| POST /bff/wallets | maker | network, mode |
| POST /bff/freeze | risk | `{}` |
| POST /bff/unfreeze-requests | risk | `{}` |
| POST /bff/unfreeze-requests/{id}/decisions | checker | digest, decision |
| POST /bff/operations/cases/{id} | risk | state, note |
| POST /bff/operations/stops | risk | scope, target, reason |
| POST /bff/operations/changes | risk | kind, target, value, reason |
| POST /bff/operations/changes/{id}/decisions | checker | digest, decision |
| POST /bff/operations/rebalances | maker | wallet, target_wallet, amount_atomic |
| POST /bff/operations/asset-intents | maker | network, mode, asset, action |
| POST /bff/alerts/{id}/ack | risk | `{}` |
| POST /bff/reconciliations/{id} | risk | digest |

Transfer, dengeleme ve varlık kararlarını Ripple Policy yönetir. BFF transfer ve asset-intent karar uçlarını yayımlamaz. Yerel checker, dondurmayı kaldırma ve operasyon konfigürasyon değişikliklerini karara bağlar. Kurumun SessionSigner uygulaması checker kararında MFA ile karara özel kanıt üretmelidir. Salt okuma için risk yetkisi ayrıca doğrulanır. Okuma izni, risk rolüyle yazma yetkisi vermez.

Geçmiş türleri wallets, transfers, alerts, events, intents ve reconciliations olabilir. Sayfa 0–99999 aralığındadır. Arama 1–64 ASCII harf, rakam, nokta, alt çizgi veya tire içerir. Tek alt çizgi tüm kayıtları seçer. Makbuz anahtarı ve işlem kimlikleri 32 küçük hex karakteridir. URL yolundaki makbuz anahtarını erişim günlüklerinde maskeleyin.

Üretimde tüm POST istekleri ve makbuz ile Policy GET sorguları, overview.platform değerini tek bir `X-Expected-Platform` başlığında göndermelidir. SessionSigner.Proof(token, signature, firm) içindeki firm alanını kurum doğrulanmış oturumdan aynı tokenın firm kimliğiyle doldurur. Başlık yalnız görünüm tutarlılığı önkoşuludur. Yetki sağlamaz. Oturumdaki platform farklıysa backend çağrılmaz. Çoğul başlık reddedilir. Demoda bu başlık isteğe bağlıdır, değerleri Atlas Trading ve orion olabilir.

BFF her istekte yolu önceden tanımlı listeyle eşleştirir ve `/bff/` önekini `/v1/` olarak dönüştürür. Kimlik ve rol bilgisi başlık veya formdan geçirilmez. POST için aynı origin, application/json, en fazla 4096 bayt ve 32 küçük hex karakterlik Idempotency-Key gerekir. Gövde imza ile gönderim arasında yeniden serileştirilmez. Sorgu parametreleri, imza ve Bearer başlıkları tarayıcıdan kabul edilmez.

Bağlantı süresi 2 saniye, toplam bekleme bütçesi 8 saniye, yanıt sınırı 2 MiB. BFF otomatik POST tekrarı yapmaz. Backend 4xx yanıtlarından yalnız hata kodu ve işlem yönergesi alanları aktarılır. Yanıt kaybı, yönlendirme, geçersiz yanıt veya 5xx durumunda POST için BFF_RESULT_UNKNOWN döner. Önce durum kontrol edilmelidir. Yeni anahtarla tekrar gönderim yapılmamalıdır.

## Yerel demo

`CUSTODY_DEMO=true` ve her oturumda yeni oluşturulmuş 64 hex karakterlik aynı `CUSTODY_DEMO_SECRET` iki yerel süreçte bulunmalıdır. Demo yalnızca 127.0.0.1:18180 üzerinden yerel test backend’ine bağlanır. Uygulama HTTP dinleme portu 18181 olan test sunucusuna sentetik maker, risk ve checker kimlikleriyle bağlanır. Yerel tarayıcı kullanıcısı maker ve risk işlemlerini yapabilir. X-Demo-Platform başlığı atlas (varsayılan) veya orion sentetik verisini seçer. İki yerel karar rotasında ayrıca X-Demo-Checker başlığı 1 veya 2 olmalıdır. Bu kimlikler ve MFA kanıtları yalnız simülasyon içindir. Demo dışındaki BFF bu başlıkları reddeder. Bu süreçte kişisel veya üretim verisi kullanılmamalıdır. Demo kimlikleri ve imzaları üretim entegrasyonuna uygun değildir. prod ve production profillerinde demo etkinleştirilemez.

## Kurum entegrasyonu

- `SessionSigner` bean’i kurumun kimlik servisini kullanarak sunucu tarafında oturumu doğrulamalı, platformu belirlemeli ve istenen rolü ve eylemi kullanıcı özelinde denetlemelidir. Erişim reddinde null döner. Backend için doğrulanmış JWT ve POST imzasını üretir. Kullanıcının rolü değiştiğinde eski yetkiyi kullanmamalıdır.
- Kimlik girişini yöneten kurum bileşeni `__Host-custody` adlı 32–256 karakterli opak oturum kimliğini Secure, HttpOnly, SameSite=Strict ve Path=/ ile vermelidir. Oturum açma ve iptal mekanizması bu modülün dışındadır.
- `CUSTODY_ORIGIN` dış HTTPS origin’idir. `CUSTODY_BACKEND` güvenilen backend’in HTTPS origin’idir. Yollar ve sondaki / eklenmez. Gelen TLS kurum ağ geçidinde sonlanır. JVM’in varsayılan TLS bağlamında kurumun istemci sertifikası ve güven deposu sağlanmalıdır. JWT bu istemci sertifikasına bağlı olmalıdır. Backend erişimini ağ katmanında yalnız yetkili sunucularla kısıtlayın.
- Statik kaynaklarla API aynı origin üzerindedir. CSP connect-src self kuralı UI içinden başka origin’lere fetch erişimini sınırlar. Kısıtlı statik dizine yalnız yayımlanacak herkese açık dosyalar yerleştirilmelidir.

## Deney kapsamı

`mvn -o -B package` altındaki GatewayTest gerçek loopback HTTP sunucusuyla ham bayt imzasını, tekrar anahtarını, girdi kontrollerini, rol seçimini, hata maskelemeyi ve boyut sınırını sınar. StaticBoundaryTest kardeş UI dizinini kullanarak gerçek HTTP ile açılışı ve adaptörsüz reddi kontrol eder. Yerel port açma yetkisi gerekir. Gerçek kurum oturumu ve mTLS bağlantıları ayrıca doğrulanmalıdır.
