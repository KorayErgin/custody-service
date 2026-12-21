# Cold Custody Proxy 0.8.0

Java 21, Maven, Spring Boot 3.5.16 ve PostgreSQL. Kurum içi geliştirme sürümü. Gerçek para veya anahtar kullanmayın. Üretim bağlantıları kapalıdır.

```mermaid
flowchart LR
    P[Trading platformu] -->|Bearer ve POST imzası| A[Spring Security]
    A --> R[REST ve risk kontrolleri]
    R --> D[(PostgreSQL)]
    D --> W[Gönderim ve durum sorgusu]
    W -. VaultPort TODO .-> V[Vault 1.43]
    V -. Kurum içi besleme .-> Q[RabbitMQ]
    Q --> E[Tip ve domain doğrulama]
    E --> D
    D --> O[Kalıcı yayın kuyruğu]
    O --> K[Tek Kafka topic]
    K --> P
```

## 0.8 geçişi

V7–V10 şema geçişlerini ve [rol izinlerini](ops/runtime-grants.sql) uygulayın. Dış bağlantı ve üretim kurallarını onaylamadan gönderimi açmayın. V7 bekleyen dondurma kaldırma taleplerini, V8 alarmları, V9 kesin ret kanıtını, V10 PostgreSQL ret kaydı korumasını ekler.

[Mutabakat ve süre sonu](ops/reconciliation.md) · [Dondurma kaldırma](ops/unfreeze.md) · [Alarmlar](ops/alerts.md) · [Anomali kontrolleri](ops/behavior.md)

[Platform OpenAPI 3.1](openapi.json) · [İmza ve olay sözleşmesi](ops/integration.md) · [İmzalı HTTP kabul testi](src/test/java/studio/custody/SignedApiIT.java)

V6 geçişi domain sahipliğini ve dış referans eşlemelerini ekler. Güncel rol izinlerini uygulayın. Şema geçişi tek başına dış bağlantıları açmaz.

Önce [işletim kılavuzunu](ops/README.md) okuyun. Özellikle 0.5 sürümünden kalan açık işlemler mutabakat gerektirir. Üretim profili, denetim arşivi, kimlik kayıtları ve yedekten dönüş adımları kılavuzda. [Yerel kabul testleri](#yerel-kabul-testi) gerçek Vault ve HSM bağlantılarını kapsamaz.

## Derleme ve başlatma

JDK 21 ile bu dizinde çalıştırın. Önce PostgreSQL'de boş, ayrılmış veritabanı oluşturulmalı. Flyway ilk açılışta şemayı kurar. CUSTODY_DB_URL, CUSTODY_DB_USER, CUSTODY_DB_PASSWORD değişkenlerini kurumun sır yönetiminden sağlayın. Yerel dinleme adresi 127.0.0.1:8080. Üretim öncesi TLS ve ağ erişim kuralları zorunlu kabul edildi.

```sh
mvn package
java -jar target/custody-proxy-0.8.0.jar
```

Varsayılan kurulumda ağ ve kullanıcı tanımı yok. Her firma için tenant ve her etkin ağ için policy satırı gerekir. policy.alias tek onaylı hedef takma adıdır. single_limit ve day_limit ücret dahil atomik birimde, per_minute pozitif işlem adedidir. revision her politika değişiminde artırılmalı. Politika yöneticisi de aynı tenant satırını FOR UPDATE ile kilitlemelidir. Kurum onaylı limit ve adres olmadan kayıt eklemeyin.

## Platform API

Her çağrı Authorization Bearer JWT gerektirir. POST için ayrıca X-Signature, 12–80 karakterlik benzersiz Idempotency-Key (harf, rakam, alt çizgi veya tire), Content-Length ve application/json gerekir. Tekrar aynı anahtar ve aynı istek ilk yanıtı döndürür. Güncel durum GET ile alınır. Başarılı yanıtlar HTTP 200. İstek kaydı transferin gerçekleştiğini göstermez.

| Yol | Rol ve girdi |
|---|---|
| GET /v1/networks | Firmaya açılmış ağlar |
| POST /v1/wallets | maker · `{"network":"bitcoin"}` |
| GET /v1/wallets/{id} | Firma içi durum ve komut özeti |
| GET /v1/wallets/{id}/balance | Doğrulanmış bakiye ve rezervasyon sonrası kullanılabilir tutar |
| POST /v1/transfers | maker · `{"network":"bitcoin","wallet":"<32 hex>","destination":"cold","amount_atomic":"1000"}` |
| GET /v1/transfers/{id} | Durum, digest ve onaylanacak tam payload metni |
| POST /v1/transfers/{id}/decisions | checker · `{"digest":"<64 hex>","decision":"approve"}` veya reject |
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
- Transfer için başlatandan ayrı iki kişi, 15 dakika süre ve işlem bazlı MFA varsayıldı. Karar JWT'sinde son 120 saniyeye ait mfa_at ve digest gerekir. İkinci alan boşluksuz UTF-8 `["custody-decision-v1","<işlem digest>","approve"]` dizisinin küçük harf SHA-256 hex özetidir. Ret için reject kullanılır. Cüzdan açılışında tek maker varsayıldı.
- VaultPort TODO. Vault143 hesap ve emir gövdesini eşler. Kurumdaki domain, soğuk hesap, adres listesi, sağlayıcı yetkilendirmesi, imzalama ve Thales Luna bağlantısı entegrasyon sahibinde. Kurulu Vault'ta test edilmedi. Bakiye sürümü monoton olmalı ve mutabakatı kanıtlamalı. HTTP 202 ve lastUpdatedAt yeterli kanıt sayılmaz.
- CUSTODY_DISPATCH_ENABLED varsayılan false. Etkinleşince READY kayıtları kontrol edilir. Gönderimden önce UNKNOWN kalıcılaştırılır. Yanıt kaybında yalnız status sorgulanır. Kanıtsız ret veya gönderim öncesi çökmede rezervasyon tutulur. Sadece durum sorgusu için CUSTODY_RECONCILE_ENABLED=true kullanılabilir. Üretim arşivi, alarm aktarımı, kurumsal eşikler ve gerçek Vault kanıtı açık.

## RabbitMQ ve Kafka

Mevcut güvenilir kuyruğa erişim için Spring RabbitMQ ve Kafka ayarlarını haricen verin. Her platform güven alanı için ayrı servis, veritabanı, kuyruk ve erişim listesi kullanın. Bütün izinli olay tipleri aynı topic'e gider.

```properties
custody.bridge.enabled=true
custody.bridge.queue=<mevcut-kuyruk>
custody.bridge.domains=<virgülle-ayrılmış-domain-UUID-listesi>
custody.bridge.topic=<tek-platform-topic>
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
java ops/VerifyPackage.java target/custody-proxy-0.8.0.jar ops/libraries.sha256
```

Normal Maven testleri yerel ve H2 tabanlıdır. verify-local.sh gerçek PostgreSQL ve broker testlerini de çalıştırır. verify-recovery.sh ayrı JVM ve geri yüklenmiş veritabanı kullanır. Gerçek saklama bağlantıları bu testlerin dışındadır.
