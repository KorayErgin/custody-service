# Trading Platform Custody Proxy 0.15.0

Java 21, Maven, Spring Boot 3.5.16 ve PostgreSQL. Kurum içi geliştirme sürümü. Gerçek para veya anahtar kullanmayın. Üretim bağlantıları kapalıdır.

## Operasyon paneli ve dengeleme

GET /v1/operations/overview risk rolüyle tek platformun operasyon verisini döndürür. POST /v1/operations/rebalances maker rolü, imza ve tekrar anahtarı gerektirir. Tutar atomik birimde tamsayı metnidir. Finansal onayları Ripple Policy yönetir. [V20–V22 geçişi ve entegrasyonlar](ops/control-desk.md).

V19 ile gelen rebalance_route kayıtlarını kurum platform kilidi altında, ağ ve adres sahipliğini bağımsız doğrulayarak yönetmelidir. Bir kaynak için tek hedef tanımlanır. Değişiklikte revizyon artmalıdır. Adresin sağlayıcının kanonik biçiminde verilmesi ve politikanın hedef takma adı ile eşleşmesi gerekir. Kayıtlı iç adresler aynı platform ve ağdaki standart transferlere kapalıdır. Karşılaştırma büyük ve küçük harf farkını yok sayar. Harf duyarlı ağlarda bu durum ihtiyatlı ek ret oluşturabilir. Ağ bazlı adres normalizasyonu kurumsal adaptörde ayrıca doğrulanmalıdır.

```mermaid
flowchart LR
    P[Trading platformları] -->|Bearer ve POST imzası| A[Spring Security]
    A --> R[REST ve risk kontrolleri]
    R --> D[(PostgreSQL)]
    D --> W[Gönderim ve durum sorgusu]
    W -. Soğuk VaultPort .-> V[Vault 1.43]
    W -. Sıcak VaultPort .-> V
    V -. Kurum içi besleme .-> Q[RabbitMQ]
    Q --> E[Tip ve domain doğrulama]
    E --> D
    D --> O[Kalıcı yayın kuyruğu]
    O --> K[Platform başına tek Kafka topic]
    K --> P
    F[Bağımsız defter ve sağlayıcı kapanışları] --> B[Gün sonu kontrolü]
    B --> D
    D --> S[Alarm kuyruğu]
    S -->|mTLS| I[Kurum SIEM]
    D --> Y[Şifreli ve imzalı yedek]
```

## 0.13 operasyon yönetimi

[V18 kurulum ve operasyon controller’ları](ops/operations.md) · [Varlık dengeleri](ops/balances.md) · [Kesici ve kesici olmayan hatalar](ops/errors.md)

Üretimde node gözlemi zorunludur. İlk intent için ayrıca kurumun güvenilir AssetIntentPort uygulaması gerekir. 202 kabulü etkinleştirme veya kaldırma kanıtı değildir.

## 0.12 geçişi

[V17 kurulum ve sıcak cüzdan akışı](ops/platforms.md) · [Platforma özel Kafka yönlendirmesi](ops/routing.md)

## 0.11 ön koşulları

V16 ile [imzalı arşiv teyidi](ops/retention.md) eklenir. Gönderici yalnız prod profiliyle etkinleşir. İzinler açılışta ve her yeni gönderim öncesi yeniden kontrol edilir. Eski makbuzlar için bağımsız yeniden doğrulama gerekir. [Geçiş kılavuzunu](ops/assurance.md) uygulamadan gönderimleri açmayın.

[İmzalı HTTP ölçümü](ops/http-capacity.md) · [Senkron veritabanı geçişi](ops/failover.md) · [Çevrimdışı anomali ölçümü](ops/calibration.md)

## 0.10 geçişi

[Üretim kontrolleri ve geçiş adımları](ops/assurance.md) V13–V15 geçişini, JWT sertifika bağını, bağımsız saklama kanıtını ve risk-v2 uyumluluğunu açıklar. [İki JVM provası](ops/ha.md) ve [yük testi](ops/capacity.md) yerel kabul için ayrı çalışır. Test ortamı varsayılanlarında canlı dış gönderim kapalıdır.

## 0.9 geçişi

V11 ile risk profilleri, kesinleşme sürümleri, günlük mutabakat ve SIEM teslim kayıtları eklenir. V12 PostgreSQL üzerinde kapanan günü korur. Önce gönderimi durdurun ve [mutabakat kurulumunu](ops/books.md) tamamlayın. [Çalışma rolü izinlerini](ops/runtime-grants.sql) yeniden uygulayın. Üretim profilinde gönderim için günlük kontrol ve [SIEM](ops/siem.md) zorunludur. [Kurtarma provası](ops/recovery.md) ayrı bir geçici kümede çalışır.

## 0.8 geçişi

V7–V10 şema geçişlerini ve [rol izinlerini](ops/runtime-grants.sql) uygulayın. Dış bağlantı ve üretim kurallarını onaylamadan gönderimi açmayın. V7 bekleyen dondurma kaldırma taleplerini, V8 alarmları, V9 kesin ret kanıtını, V10 PostgreSQL ret kaydı korumasını ekler.

[Mutabakat ve süre sonu](ops/reconciliation.md) · [Dondurma kaldırma](ops/unfreeze.md) · [Alarmlar](ops/alerts.md) · [Anomali kontrolleri](ops/behavior.md)

[Platform OpenAPI 3.1](openapi.json) · [İmza ve olay sözleşmesi](ops/integration.md) · [İmzalı HTTP kabul testi](src/test/java/studio/custody/core/SignedApiIT.java)

V6 geçişi domain sahipliğini ve dış referans eşlemelerini ekler. Güncel rol izinlerini uygulayın. Şema geçişi tek başına dış bağlantıları açmaz.

Önce [işletim kılavuzunu](ops/README.md) okuyun. Özellikle 0.5 sürümünden kalan açık işlemler mutabakat gerektirir. Üretim profili, denetim arşivi, kimlik kayıtları ve yedekten dönüş adımları kılavuzda. [Yerel kabul testleri](#yerel-kabul-testi) gerçek Vault ve HSM bağlantılarını kapsamaz.

## Derleme ve başlatma

JDK 21 ile bu dizinde çalıştırın. Önce PostgreSQL'de boş, ayrılmış veritabanı oluşturulmalı. Flyway ilk açılışta şemayı kurar. CUSTODY_DB_URL, CUSTODY_DB_USER, CUSTODY_DB_PASSWORD değişkenlerini kurumun sır yönetiminden sağlayın. Yerel dinleme adresi 127.0.0.1:8080. Üretim öncesi TLS ve ağ erişim kuralları zorunlu kabul edildi.

```sh
mvn package
java -jar target/custody-proxy-0.15.0.jar
```

Varsayılan kurulumda ağ ve kullanıcı tanımı yok. Her firma için tenant ve her etkin ağ için policy satırı gerekir. policy.alias tek onaylı hedef takma adıdır. single_limit ve day_limit ücret dahil atomik birimde, per_minute pozitif işlem adedidir. revision her politika değişiminde artırılmalı. Politika yöneticisi de aynı tenant satırını FOR UPDATE ile kilitlemelidir. Kurum onaylı limit ve adres olmadan kayıt eklemeyin.

## Platform API

Her çağrı Authorization Bearer JWT gerektirir. POST için ayrıca X-Signature, 12–80 karakterlik benzersiz Idempotency-Key (harf, rakam, alt çizgi veya tire), Content-Length ve application/json gerekir. Tekrar aynı anahtar ve aynı istek ilk yanıtı döndürür. Güncel durum GET ile alınır. Başarılı yanıtlar HTTP 200. İstek kaydı transferin gerçekleştiğini göstermez.

| Yol | Rol ve girdi |
|---|---|
| GET /v1/networks | Firmaya açılmış ağlar |
| POST /v1/wallets | maker · `{"network":"bitcoin"}` veya `{"network":"bitcoin","mode":"hot"}` |
| GET /v1/wallets/{id} | Firma içi durum ve komut özeti |
| GET /v1/wallets/{id}/balance | Doğrulanmış bakiye ve rezervasyon sonrası kullanılabilir tutar |
| POST /v1/transfers | maker · `{"network":"bitcoin","wallet":"<32 hex>","destination":"cold","amount_atomic":"1000"}` |
| GET /v1/transfers/{id} | Durum, digest ve onaylanacak tam payload metni |
| POST /v1/transfers/{id}/decisions | Eski test akışı. Ripple modunda reddedilir |
| POST /v1/freeze | risk · `{}` yeni yazma ve gönderim kararlarını durdurur. Başlamış gönderimleri geri alamaz. |
| GET /v1/events | risk · firmanın son 100 yerel denetim kaydı |

Ağ kodları bitcoin, dogecoin, ethereum, avalanche-c, solana, litecoin ve cardano. Yalnız yerel varlıklar. Ücret ve tutar pozitif tam sayı metinleridir. Ağ başına adres doğrulama, hesap eşleme ve ücret kanıtı bağlayıcıdadır.

| GET /v1/reconciliations | risk · UNKNOWN kayıtları, isteğe bağlı afterId |
| POST /v1/reconciliations/{id} | risk · digest ile durum sorgusunu öne alır |
| GET /v1/alerts | risk · açık firma alarmları |
| POST /v1/alerts/{id}/ack | risk · alarmı gördüğünü kaydeder |
| POST /v1/unfreeze-requests | risk · dondurma kaldırma talebi |
| GET /v1/unfreeze-requests/{id} | risk veya checker · talep durumu |
| POST /v1/unfreeze-requests/{id}/decisions | checker · MFA bağlı karar |

## Güven sınırları ve yapılacaklar

- CUSTODY_SECURITY_ISSUER, CUSTODY_SECURITY_AUDIENCE ve CUSTODY_SECURITY_JWK_SET_URI (HTTPS, RS256) tanımlayın. JWT alanları iss, aud, sub, firm, person, role, jti, iat ve exp. Azami ömür 900 saniye. LiveAuthority aktif kimliği ve token iptalini, DispatchAuthority gönderim anındaki yetkiyi kontrol etmeli. Bu bean'ler yokken ilgili işlemler kapalıdır.
- PlatformJws isteğe bağlı RS256 imza denetimi sağlar. Kurum sözleşmesi farklıysa SignatureVerifier bean sağlayın. Tek doğrulayıcı etkin olmalıdır. Doğrulayıcı olmadan imzalı POST işlenmez. Test kimlikleri JAR içinde yoktur.
- Yerel kontrol ve dondurma kaldırma kararları başlatandan farklı iki kişiye ve işlem bazlı MFA doğrulamasına bağlıdır. Ripple işlemlerinde yeter sayıyı ve sırayı sağlayıcı belirler.
- VaultPort TODO. Vault143 hesap ve emir gövdesini eşler. Kurumdaki domain, sıcak ve soğuk hesap, adres listesi, sağlayıcı yetkilendirmesi, imzalama ve Thales Luna bağlantısı entegrasyon sahibinde. Kurulu Vault'ta test edilmedi. Bakiye sürümü monoton olmalı ve mutabakatı kanıtlamalı. HTTP 202 ve lastUpdatedAt yeterli kanıt sayılmaz.
- CUSTODY_DISPATCH_ENABLED varsayılan false. Etkinleşince READY kayıtları kontrol edilir. Gönderimden önce UNKNOWN kalıcılaştırılır. Yanıt kaybında [V27 bağından salt okunur makbuz kurtarması](ops/control-desk.md) ve bağımsız durum sorgusu kullanılır. Kanıtsız ret veya gönderim öncesi çökmede rezervasyon tutulur. Sadece durum sorgusu için CUSTODY_RECONCILE_ENABLED=true kullanılabilir. Üretim arşivi, alarm aktarımı, kurumsal eşikler ve gerçek Vault kanıtı açık.

## RabbitMQ ve Kafka

Mevcut güvenilir kuyruğa erişim için Spring RabbitMQ ve Kafka ayarlarını haricen verin. Her platforma ayrı topic ve okuma yetkisi verin. Aynı platformun tüm izinli olay tipleri tek topic’e gider.

```properties
custody.bridge.enabled=true
custody.bridge.queue=<mevcut-kuyruk>
custody.bridge.domains=<virgülle-ayrılmış-domain-UUID-listesi>
custody.bridge.isolated=true
spring.rabbitmq.addresses=<TLS-broker-adresi>
spring.kafka.bootstrap-servers=<broker-listesi>
spring.kafka.properties.security.protocol=SSL
```

Kurumun sertifika, TLS güven deposu, broker kullanıcıları ve ACL ayarları ayrıca gerekir. RabbitMQ'da her mesajın bir UTF-8 Core_HarmonizeEvent gövdesi taşıdığı varsayıldı. Gerçek zarf ve kaynak doğrulama mekanizması teyit edilmeli. Ham gövde en çok 900000 bayt. Broker limitlerini buna göre ayarlayın.

Gelen olay, tip bazlı iş kaydı, son değişiklik ve yayın kaydı tek işlemde yazılır. Eşleşmeyen domain, bozuk içerik, bilinmeyen tip ve kimlik veya sıra çakışması karantinaya gider. Son değişiklik tablosu geç gelen olayla geri sarılmaz. Geç gelen benzersiz olay yine yayımlanır. Harici bakiye yenileme ve mutabakat bağlayıcı bekler. Olay tek başına fon serbest bırakmaz.

Kafka anahtarı domainId, değer RabbitMQ gövdesinin aynısıdır. AMQP başlıkları kopyalanmaz. Teslim en az bir kez gerçekleşir. Kafka teyidiyle veritabanı güncellemesi arasında kesinti olursa tekrar mümkündür. Tüketici domainId ve id ile tekilleştirmeli, sıra için sequenceNumber kullanmalıdır. Karantina, bekleyen yayınlar ve UNKNOWN kayıtları izlenmeli. Ham veriler için erişim, şifreleme ve saklama sürelerini kurum belirlemeli.

## Yerel kabul testi

Bu betikler yalnız boş, izole test ortamı içindir. PostgreSQL, RabbitMQ ve Kafka test imajları ile Maven bağımlılıkları önceden yerel önbellekte olmalıdır. Loopback portları 35432, 35672 ve 39092 boş olmalıdır. İki betiği aynı anda çalıştırmayın. Betikler geçici kimlik bilgileri üretir ve yalnız kendi geçici kümelerini kaldırır.

```sh
./verify-local.sh
RUNS=20 ./verify-local.sh
./ops/verify-recovery.sh
java ops/VerifyPackage.java target/custody-proxy-0.15.0.jar ops/libraries.sha256
```

Normal Maven testleri yerel ve H2 tabanlıdır. verify-local.sh gerçek PostgreSQL ve broker testlerini de çalıştırır. verify-recovery.sh ayrı JVM ve geri yüklenmiş veritabanı kullanır. Gerçek saklama bağlantıları bu testlerin dışındadır.

## Çevrimdışı Swagger UI

Java 21 ve yerel Maven deposunda org.webjars swagger-ui 5.30.1 olduğunda aşağıdaki komut, API sözleşmesini ve görüntüleme dosyalarını tek HTML içinde birleştirir. Sunucu başlatmaz. Canlı istek, token girişi ve harici doğrulama kapalıdır.

```sh
java ops/SwaggerPage.java swagger.html
```

İzole testlerde [ağ kopuşu](ops/partition.md), [imzalı arşivle iki JVM](ops/ha.md), [SIEM](ops/siem.md) ve [anomali ölçümü](ops/calibration.md) ayrı raporlanır.
