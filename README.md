# Custody Platform

Birden fazla işlem platformunun **sıcak ve soğuk cüzdanlarını** tek panelden yönetin. Cüzdan açabilir, transferleri izleyebilir, bakiyeleri dengeleyebilir ve gün sonunda kayıtları karşılaştırabilirsiniz. Her platformun cüzdanları, yetkileri ve işlem kayıtları ayrıdır.

**[Vardiyaya başla](#vardiya-rehberi) · [Transferi takip et](#transfer-takibi) · [Demoyu çalıştır](#yerel-demo)**

> [!IMPORTANT]
> **Transfer yanıtı gelmediyse tekrar göndermeyin.** `risk` rolüyle **Mutabakat** ekranında mevcut işlemi sorgulayın. [UNKNOWN durumunda izlenecek adımlar](#yanıt-gelmediyse)

| Aradığım bilgi | İlgili bölüm |
|---|---|
| Hangi işlemi kim başlatır, kim onaylar? | [Roller](#roller) · [Günlük işler](#vardiya-rehberi) |
| Platformu nasıl bağlarım? | [Mimari](#mimari) · [34 API işlemi](#api-ve-rol-kataloğu) · [39 Ripple olayı](#ripple-olayları-ve-yerel-aksiyonlar) |
| Bir işlem neden durdu? | [Güvenlik kontrolleri](#güvenlik-katmanları-ve-kontroller) · [143 hata kodu](#hata-kodları-ve-müdahale) |
| Bir davranışı nasıl doğrularım? | [Testler ve beklenen sonuçlar](#test-kataloğu) · [Kurtarma provaları](#kabul-provaları) |

**Geliştirme sürümü 0.15.0** · PostgreSQL şeması V28 · Ripple Vault 1.43.11 sözleşmesi

Demo sentetik verilerle çalışır. Kurumun gerçek Vault, kimlik, imza ve anahtar altyapısıyla kabul testleri henüz tamamlanmadı. Demoda gerçek varlık, müşteri verisi veya üretim anahtarı kullanmayın.

## Roller

| Rol | Yapabildiği işlem | Yetki sınırı |
|---|---|---|
| Talep sahibi · `maker` | Cüzdan açma, dengeleme ve varlık değişikliği talebi oluşturur. | Dış transferi işlem platformu API üzerinden başlatır. |
| Operasyon · `risk` | İşlemleri inceler, mutabakat başlatır, alarmı yönetir ve gerekirse işlemleri durdurur. | Dondurmayı kaldırmak için onay talebi açar. |
| Kontrol görevlisi · `checker` | Yerel yönetim değişikliklerini ve dondurma kaldırma taleplerini onaylar veya reddeder. | Yerel karar için başlatıcıdan farklı iki bağımsız onaycı gerekir. |

**Finansal onayları Ripple Policy belirler.** Onay merkezi, Ripple’a iletilmiş talebin güncel adımlarını ve uygun onaycılarını gösterir. Panelden Ripple adına oy verilmez.

## Vardiya rehberi

1. **Genel bakış** ekranında platformu, rolünüzü ve son veri zamanını doğrulayın.
2. **Anomali merkezi** ve **Mutabakat** ekranlarında açık vakaları ve sonucu belirsiz transferleri kontrol edin.
3. **Varlık dengesi** ekranında kullanılabilir bakiyeyi ve rezervleri karşılaştırın. Dengeleme gerekiyorsa aynı platform ve ağdaki tanımlı sıcak ve soğuk cüzdan çiftini seçin.
4. **Gün sonu** ekranında kapanış farklarını inceleyin. İç transferin iki tarafı birlikte kapanır. Açık kalan kayıtları **Vardiya raporu** ile devredin.

Panelde bir ekranı bulmak için `Ctrl + K` veya `⌘ + K` kullanın. Ekranlar rolünüze göre değişir.

<details>
<summary><strong>Cüzdan açma, transfer, dengeleme ve varlık ekleme veya kaldırma</strong></summary>

| İhtiyaç ve ekranlar | Aksiyon | Sonuç ve karar noktası |
|---|---|---|
| Yeni hesap · Cüzdanlar, Talep takibi | Ağ ve sıcak/soğuk modu seç, talep aç ve kabul kaydını sorgula. | Talep kimliğiyle izle. Cüzdan ancak bağımsız durum doğrulamasından sonra aktif olur. Sekmenin son 24 saatlik yerel takibi oturum değişince veya sekme kapanınca sona erer. |
| Dış transfer · Transferler, Onay merkezi | İşlem platformu API üzerinden talep açar. Operatör durumu ve o andaki Ripple Policy adımlarını inceler. | Tutar ve ücret rezerve edilir. Ripple onay gereksinimini belirler. Paneldeki politika okuması imza veya oy üretmez. |
| Nakit yönetimi · Varlık dengesi, Likidite ve ücretler | Kullanılabilir miktarı, rezervleri, ücretleri ve sıcak payını incele. Tanımlı rota üzerinden aynı ağdaki karşı moda dengeleme talebi aç. | Dengeleme de transfer kontrollerinden geçer. Eski veya tutarsız gözlemde harcanabilir toplam bilinmiyor olarak gösterilebilir. |
| Varlık yaşam döngüsü · Varlık yönetimi | Kayıtlı ağ, mod ve varlık için ADD veya REMOVE talebi aç. | İlk intent kabulünü izle. ACCEPTED varlığın etkinleştiğini ya da kaldırıldığını kanıtlamaz. Nihai değişikliğin teyidi kurum sürecindedir. |

</details>

<details>
<summary><strong>Alarm, müdahale, mutabakat ve gün sonu</strong></summary>

| İhtiyaç ve ekranlar | Aksiyon | Sonuç ve karar noktası |
|---|---|---|
| Şüpheli işlem · Anomali merkezi, Vaka yönetimi | Alarmı gördüğünü kaydet, vaka notu gir, incelemeye al, üst seviyeye taşı, kapat veya yanlış pozitif olarak sınıflandır. | Alarm teyidi, vaka kararı ve finansal işlem sonucu birbirinden bağımsız kaydedilir. |
| Olay müdahalesi · Acil müdahale, Politika ve adresler | İlgili kapsamı durdur veya platformu dondur. Gerekçeli değişiklik ya da dondurmayı kaldırma talebi oluştur. | Başlamış gönderim geri alınmaz. Yerel değişikliğin uygulanması ve dondurmanın kaldırılması iki bağımsız onay gerektirir. |
| Yanıt kaybı · Mutabakat | UNKNOWN işlemi bul, özetini doğrula ve durum sorgusunu öne al. | Yeni transfer yaratılmaz. Çelişkide rezerv korunur. Platform talep kaydı ile Vault makbuzu ayrı kanıtlardır. |
| Finansal kapanış · Gün sonu | Sıradaki UTC gününü karşılaştır. Fark varsa kaynak kanıtı kontrol et. | Defter, sağlayıcı ve dört kaynaklı modda zincir ile platform kanıtları değerlendirilir. İç transferle bağlı cüzdanlar birlikte kapanır. |

</details>

<details>
<summary><strong>Vardiya başlangıcı, sistem sağlığı ve devir</strong></summary>

| İhtiyaç ve ekranlar | Aksiyon | Sonuç ve karar noktası |
|---|---|---|
| Vardiyaya başlama · Genel bakış, Platform ve erişim | Platform, rol, veri zamanı ve açık uyarıları kontrol et. Ctrl/⌘ + K ile erişilebilir bir sayfa ara. | Görünüm oturuma göre daralır. Güncel olmayan veriyi yenilemeden işlem başlatma. |
| Altyapı · Düğüm durumu, Sistem sağlığı, Olay akışı | Blok yüksekliği, ağ ucu, gecikme, ölçüm yaşı, servis ve yayın kuyruğu göstergelerini incele. | Sorunun ağ, veri tazeliği veya teslimat tarafında olduğunu ayırt et. Düğüm verisi kurumun gözlem kaynağından gelir. |
| Devir · Denetim kayıtları, Kayıt arama, Vardiya raporu | Kayıt türünü seç, filtrele ve sayfaları incele. Güncel vardiya görünümünü yazdır. | Operasyon ekibi açık konuları devralır. Anlık rapor tam denetim arşivinin yerini tutmaz. |

</details>

## Transfer takibi

**Örnek** — Bir cüzdanda 100 birim kullanılabilir bakiye var. Platform 60 birim göndermek istiyor. Ücret 1 birim. Talep kabul edildiğinde 61 birim ayrılır. Başka hareket yoksa yeni işlemler için 39 birim kalır.

| Aşama | Sistemde ne olur? | Operatör ne yapar? |
|---|---|---|
| 1 · Talep hazır | `READY` durumunda limitler, adres, risk, bakiye ve yetki gönderim öncesinde tekrar kontrol edilir. | Transferler ekranında tutarı, ücreti ve hedefi doğrular. |
| 2 · Gönderim | Servis dış çağrıdan önce istek kimliğini ve Vault alanını kaydeder. Durum `UNKNOWN` olur. | Aynı işlem kimliğiyle takibe devam eder. |
| 3 · Makbuz | Ripple’ın HTTP 202 yanıtı isteğin alındığını gösterir. 61 birim hâlâ ayrılmıştır. | Onay merkezinde açık adımları inceler. |
| 4 · Sonuç | Doğrulanmış gerçekleşme `SETTLED`, kesin gerçekleşmeme kanıtı `REJECTED` sonucunu verir. | Son durumu ve güncel bakiyeyi karşılaştırır. |

### Yanıt gelmediyse

1. `risk` rolüyle **Mutabakat** ekranını açın. Platformu, işlem kimliğini ve komut özetini karşılaştırın.
2. Mevcut kaydın **durum sorgusunu öne alın**. Servis kayıp makbuzu kayıtlı istek kimliğiyle arar. Sonucu doğrulayana kadar rezervi korur.
3. Makbuz çelişkiliyse veya eski kayıtta güvenilir eşleştirme yoksa **vaka açın**. Sağlayıcı kanıtını bağımsız incelemeye gönderin. Elle makbuz oluşturmayın.

## Yerel demo

JDK 21, Maven, Node.js 22, npm, Bash, OpenSSL ve curl gerekir. `JAVA_HOME` JDK 21’i göstermelidir. Maven bağımlılıkları önbellekteyse depo kökünde çalıştırın.

```sh
./demo.sh
```

[Paneli açın](http://127.0.0.1:18180/) → **Orion** platformunu seçin → [Onay merkezinde](http://127.0.0.1:18180/#approvals) bekleyen bir kaydı açın. Hangi onay adımının açık olduğunu inceleyin. Henüz Ripple’a iletilmemiş kayıtta onaycı görünmez.

<details>
<summary><strong>İlk kurulum, bağlantı noktaları ve demoyu sıfırlama</strong></summary>

İlk çalıştırmada Maven bağımlılıklarını güvenilir deponuzdan indirin. Ardından demo betiğini çalıştırın.

```sh
(cd custody-ui && npm ci --ignore-scripts && npm test && npm run build)
mvn -B package
mvn -B -f custody-backend/pom.xml dependency:build-classpath -DincludeScope=test
./demo.sh
```

[Paneli aç](http://127.0.0.1:18180/). BFF 18180, test backend 18181 numaralı yerel portu kullanır. Demo kullanıcısı hem risk hem maker rolünde işlem yapabilir. Veriler H2 belleğindedir. Gerçek gönderim ve imzalama yapılmaz. Ctrl+C iki süreci de durdurur.

Yeni bir demo oturumunda ayrı terminalde `python3 verify-demo.py` test verilerini değiştirerek BFF akışlarını doğrular. Sıfırlamak için demoyu yeniden başlatın. Derin kabul testleri için Docker ile `cd custody-backend && ./verify-local.sh` çalıştırın.

</details>

## Mimari

Operatörün tarayıcısı yalnızca BFF ile konuşur. BFF oturumu kontrol eder ve izin verilen istekleri imzalayarak backend’e iletir. İşlem platformu kendi kimliğiyle doğrudan backend API’sini kullanır.

```mermaid
flowchart LR
    UI["Operasyon paneli"] --> BFF["BFF"]
    BFF --> BE["Custody Backend"]
    P["İşlem platformu"] --> BE
    BE --> DB[("PostgreSQL")]
    BE -->|Talep ve sorgu| V["Ripple Vault"]
    V -->|Olay| Q["RabbitMQ"]
    Q --> BE
    BE -->|Özgün olay gövdesi| K["Platforma ait Kafka konusu"]
    style BE fill:#004587,color:#fff,stroke:#004587
```

Backend talebi, rezervi ve denetim izini saklar. Kurumun Vault bağlantısı ve Thales Luna altyapısı anahtar işlemlerini yürütür. Her platformun tüm izinli olay tipleri kendisine ayrılan tek Kafka konusuna gider.

<details>
<summary><strong>Uygulama bileşenleri ve V28 geçişi</strong></summary>

- [custody-backend](custody-backend/README.md) tek Java uygulaması. `studio.custody.core` cüzdan, rezervasyon, risk ve onay kurallarını, `studio.custody.operations` operasyon API'lerini içerir.
- [custody-bff](custody-bff/README.md) Java Spring ile ekranları sunar ve yalnız izin verilen işlemleri backend'e iletir. Kurumsal oturum ve imza adaptörü sağlanana kadar normal modda API kapalıdır.
- [custody-ui](custody-ui/README.md) Türkçe operasyon panelidir. Tarayıcı backend adresi, erişim tokenı veya imza anahtarı kullanmaz.

Şema sürümü **V28**. [Geçiş ve çalışma rolü](custody-backend/ops/control-desk.md) ile [bozuk kanıtların korunması](custody-backend/ops/credit-evidence.md) adımlarını birlikte uygulayın. Uygulama sürümü 0.15.0 olarak korunmuştur.

[Kurulum, sözleşme, veri kaynakları ve geçiş](custody-backend/ops/control-desk.md) · [BFF erişim sözleşmesi](custody-bff/README.md)

</details>

<details>
<summary><strong>7 ağ ve yerel varlık kodları</strong></summary>

Saklama Merkezi, birden fazla işlem platformunun sıcak ve soğuk cüzdan operasyonlarını aynı servis üzerinden yürütür. Her istek tek platform bağlamında çalışır. Platforma ait politika, cüzdan modu, sağlayıcı bağlantısı, Vault domain’i ve Kafka hedefi ayrı ayrı yapılandırılır. Bir platformun kaynak cüzdanından diğer platforma iç dengeleme yapılamaz.

| Ağ anahtarı | Yerel varlık | Ağ anahtarı | Yerel varlık |
|---|---|---|---|
| bitcoin | BTC | ethereum | ETH |
| dogecoin | DOGE | avalanche-c | AVAX |
| solana | SOL | litecoin | LTC |
| cardano | ADA | | |

Bunlar [Ledger](custody-backend/src/main/java/studio/custody/core/Ledger.java) içindeki ağ eşleşmeleridir. Her platform yalnız etkin ağlarını görür. Gerçek ağda işlem için ilgili sağlayıcı bağlantısı ve kurum kabulü gerekir. Tutarlar en küçük birimin tam sayı karşılığıyla taşınır. Ağlar arası ortak bir fiyat ya da portföy değeri hesaplanmaz.

</details>

<details>
<summary><strong>Otomatik görevler, hata davranışı ve veri kaynakları</strong></summary>

| Bileşen | Tetikleyici ve aksiyon | Hata veya belirsizlikte davranış |
|---|---|---|
| [Dispatcher](custody-backend/src/main/java/studio/custody/core/Dispatcher.java) | Gönderim etkinse READY işlemlerini tarar. Aynı platformun işleri bir işçi grubunda sıralanır, platformlar arasında paralellik ayarlanabilir. Gönderilmemiş süre aşımına uğrayan talepler ayrıca taranır. | Uzak yazmadan önce UNKNOWN kaydedilir. Mutabakat görevi yalnız durum okur. Kabul makbuzu tek başına transferi kesinleştirmez. |
| [DailyBooks](custody-backend/src/main/java/studio/custody/core/DailyBooks.java) | Etkinse aktif cüzdanların sıralı UTC kapanışlarını tarar. Bağımsız toplayıcılar kapanış kanıtlarını sağlar. | Eksik veya uyumsuz kanıtta kapanış bekler. Mühürlenmiş sonuç normal düzeltmeyle değiştirilmez. |
| [Olay köprüsü](custody-backend/src/main/java/studio/custody/events/EventBridge.java) | RabbitMQ’dan gelen olayın domain’ini ve kimliğini doğrular. Yerel kayıt ve yayın kuyruğu üzerinden orijinal gövdeyi platforma ait Kafka konusuna iletir. Her platformda olay türleri aynı konuyu paylaşır. | Tekrar ve karantina ayrı izlenir. Kuyruk teslimi yinelenebileceğinden tüketici olay kimliğine göre tekrarları ayırmalıdır. |
| [Olay aksiyonları](custody-backend/src/main/java/studio/custody/events/EventActions.java) | Intent, transfer, zincir işlemi, hesap veya bakiye olaylarını kayıtlı referanslarla eşler. Karantina, uyum, güven, defter ve politika olaylarını incelemeye kaydeder. | Eşleşen belirsiz işlemde sorgu öne alınabilir. Olay tek başına finansal kararı değiştirmez. |
| [Alarm izleme](custody-backend/src/main/java/studio/custody/core/AlertsMonitor.java), [denetim arşivi](custody-backend/src/main/java/studio/custody/core/AuditArchive.java) ve [SIEM](custody-backend/src/main/java/studio/custody/core/SiemDelivery.java) | Etkinleştirilen görevler risk göstergelerini tarar, denetim kayıtlarını arşive ve bildirimleri kurum sistemine iletir. | Yerel kayıt ile bağımsız teslim kanıtı farklıdır. Gerçek arşiv ve SIEM bağlantısı kurumca sağlanmalıdır. |

Kurumun oturum açma, imzalama, Vault erişimi, doğrulanmış durum okuma, yetkili gözlem ve kanıt kaynakları ayrıca bağlanır. Thales Luna anahtar işlemleri bu servisin dışındadır. [Operasyon betikleri](custody-backend/ops/) kapasite, kalibrasyon, yüksek erişilebilirlik, ağ ayrışması, yedekten dönüş ve devralma provalarını içerir. Bu betiklerin varlığı canlı hizmet seviyesi taahhüdü oluşturmaz.

</details>

## API ve rol kataloğu

Platform çağrıları Bearer JWT gerektirir. POST isteklerinde ayrıca `X-Signature` ve `Idempotency-Key` kullanılır. Aynı isteği aynı anahtarla tekrarladığınızda ilk yanıt döner. Güncel durum için ilgili GET çağrısını kullanın.

[OpenAPI](custody-backend/openapi.json) · [BFF sözleşmesi](custody-bff/README.md) · [İzin verilen yollar](custody-bff/src/main/java/studio/custody/bff/Gateway.java)

**BFF = Evet** olan 18 işlemde panel `/v1/` yerine `/bff/` kullanır. **Tümü** ilgili platformdaki yetkili rolleri kapsar. Yerel karar moduna özgü finansal onay uçları Ripple modunda kapalıdır.

<details>
<summary><strong>Ağlar, cüzdanlar ve bakiyeler</strong></summary>

| Metot ve yol | Rol | BFF | Aksiyon ve beklenen sonuç |
|---|---|---|---|
| `GET /v1/networks` | Tümü | Hayır | Platformda etkin ağ ve yerel varlık eşleşmelerini listele. |
| `POST /v1/wallets` | maker | Evet | Ağ ve mod ile cüzdan talebi kaydet. Mod verilmezse backend soğuk modu seçer. |
| `GET /v1/wallets/{id}` | Tümü | Hayır | Cüzdan talebinin son durumunu oku. |
| `GET /v1/wallets/{id}/balance` | Tümü | Hayır | Aktif cüzdanın sağlayıcı bakiyesini sorgula. Kullanılabilir miktar, toplam, sürüm ve gözlem zamanı döner. |
| `GET /v1/operations/balances` | risk | Hayır | Ağ ve mod bazında cüzdan sayısı, toplam, rezerve, kullanılabilir ve eski gözlem sayılarını oku. |

</details>

<details>
<summary><strong>Transfer, dengeleme, onay adımları ve makbuzlar</strong></summary>

| Metot ve yol | Rol | BFF | Aksiyon ve beklenen sonuç |
|---|---|---|---|
| `POST /v1/transfers` | maker | Hayır | Cüzdan, ağ, hedef ve atomik tutarla dış transfer talebi kaydet. |
| `GET /v1/transfers/{id}` | Tümü | Hayır | Transferin işlem kaydını izle. |
| `POST /v1/transfers/{id}/decisions` | checker | Hayır | Yerel karar modunda özetle onayla veya reddet. Ripple Policy modunda kapalıdır. |
| `POST /v1/operations/rebalances` | maker | Evet | Kaynak, hedef cüzdan ve atomik tutarla iç transfer talebi oluştur. |
| `GET /v1/operations/policy/{id}` | risk | Evet | Ripple’daki güncel durumu ve açık adımların uygun onaycılarını sorgula. |
| `GET /v1/operations/receipts/{id}` | Tümü | Evet | Kendi isteğinin idempotency anahtarıyla yerel kabul kaydını bul. |

</details>

<details>
<summary><strong>Varlık ekleme ve kaldırma</strong></summary>

| Metot ve yol | Rol | BFF | Aksiyon ve beklenen sonuç |
|---|---|---|---|
| `POST /v1/operations/asset-intents` | maker | Evet | Varlık ekleme veya kaldırma talebini kaydet. |
| `GET /v1/operations/asset-intents/{id}` | Tümü | Hayır | Durumu ve varsa kabul edilen uzak istek kimliğini oku. |
| `POST /v1/operations/asset-intents/{id}/decisions` | checker | Hayır | Yalnız yerel karar modunda varlık değişikliğine oy ver. |

</details>

<details>
<summary><strong>Mutabakat ve gün sonu</strong></summary>

| Metot ve yol | Rol | BFF | Aksiyon ve beklenen sonuç |
|---|---|---|---|
| `GET /v1/reconciliations` | risk | Hayır | UNKNOWN kayıtlarını 100’lük gruplar halinde getir. Sonraki grup için afterId kullan. |
| `POST /v1/reconciliations/{id}` | risk | Evet | Güncel digest ile salt okunur sağlayıcı kontrolünü öne al. |
| `GET /v1/wallets/{id}/reconciliation` | risk | Hayır | Cüzdanın son gün kapanışı ve güncelliğini oku. |
| `POST /v1/wallets/{id}/reconciliation` | risk | Evet | Sıradaki günün kanıtlarını kontrol et ve sonucu kaydet. |

</details>

<details>
<summary><strong>Alarmlar, vakalar, denetim ve geçmiş</strong></summary>

| Metot ve yol | Rol | BFF | Aksiyon ve beklenen sonuç |
|---|---|---|---|
| `GET /v1/events` | risk | Hayır | Son 100 platform denetim kaydını oku. Bu uç ham RabbitMQ akışını sunmaz. |
| `GET /v1/alerts` | risk | Hayır | Öncelikli açık alarmları incele. |
| `POST /v1/alerts/{id}/ack` | risk | Evet | Alarmın görüldüğünü kaydet. |
| `GET /v1/operations/history/{kind}/{page}/{q}` | risk | Evet | wallets, transfers, alerts, events, intents veya reconciliations içinde ara. Sayfa 0’dan başlar, her sayfa 50 kayıt, tümü için q değeri `_`. |
| `POST /v1/operations/cases/{id}` | risk | Evet | Durum ve not ile vaka hareketi kaydet. |

</details>

<details>
<summary><strong>Durdurma, dondurma ve kontrol değişiklikleri</strong></summary>

| Metot ve yol | Rol | BFF | Aksiyon ve beklenen sonuç |
|---|---|---|---|
| `POST /v1/freeze` | risk | Evet | Platformu dondur, önceki kaldırma taleplerini geçersiz kıl. |
| `POST /v1/unfreeze-requests` | risk | Evet | Dondurmayı kaldırmak için yeni talep aç. |
| `GET /v1/unfreeze-requests/{id}` | risk, checker | Hayır | Talebin güncel durumunu oku. |
| `POST /v1/unfreeze-requests/{id}/decisions` | checker | Evet | MFA ile karar ver. İkinci geçerli onay dondurmayı kaldırır, ret talebi sonlandırır. |
| `POST /v1/operations/stops` | risk | Evet | Ağ, varlık, sıcak/soğuk mod, cüzdan veya tüm çekimler için gerekçeli durdurma uygula. |
| `POST /v1/operations/changes` | risk | Evet | Tek işlem veya günlük limit, asgari rezerv, sıcak hedef yüzdesi, adres izni/engeli, istemci engeli/geri açma veya durdurma kaldırma değişikliğini öner. |
| `POST /v1/operations/changes/{id}/decisions` | checker | Evet | Geçerli özet ve MFA ile yerel değişikliği onayla veya reddet. İkinci onayda yeni sürüm uygulanır. |

</details>

<details>
<summary><strong>Operasyon özeti, düğümler ve hata sözlüğü</strong></summary>

| Metot ve yol | Rol | BFF | Aksiyon ve beklenen sonuç |
|---|---|---|---|
| `GET /v1/operations/nodes` | risk | Hayır | Ağ bazında senkronizasyonu ve engelleme durumunu incele. |
| `GET /v1/operations/errors` | risk | Hayır | Hata kodlarını, kesici olup olmadıklarını ve işlem yönergelerini sorgula. |
| `GET /v1/operations/overview` | Tümü | Evet | Rolün görebildiği platform özetini getir. |
| `GET /v1/operations/desk` | Tümü | Evet | Role göre operasyon, rota veya onay verilerini getir. |

</details>

## Güvenlik katmanları ve kontroller

**Gönderimden önce** servis kimliği, yetkiyi, imzayı, bakiyeyi ve risk kurallarını kontrol eder. **Gönderimden sonra** sağlayıcı kanıtını doğrular, rezervi günceller ve kapanış kayıtlarını karşılaştırır.

Varlık anahtarları bu serviste tutulmaz. Kimlik sağlayıcısı, sertifikalar, Vault erişimi, imzalama, düğüm ve muhasebe verileri, arşiv ve ağ erişim kuralları kurumun sorumluluğundadır.

<details>
<summary><strong>Kimlik, imza, yetki ve görev ayrılığı</strong></summary>

| Katman ve uygulama noktası | Kontrol | Başarısızlıkta etki |
|---|---|---|
| Tarayıcı ve [BFF](custody-bff/README.md) | Aynı origin, CSP, kısıtlı statik dosyalar, tanımlı yol ve metotlar, girdi ve yanıt boyutu, rol ve oturum ayrımı, hata maskeleme. Kurumun opak `__Host-custody` çerezi için Secure, HttpOnly ve SameSite=Strict gerekir. | İzin verilmeyen çağrı iletilmez. Kurumsal SessionSigner yoksa normal modda 503 döner. |
| Taşıma ve başlatma · ProductionGuard | `prod` profilinde sunucu mTLS, HTTPS issuer ve JWK adresi, PostgreSQL verify-full, ayrı Flyway rolü, açık günlük kapanış ve zorunlu bileşenlerin tekil kaydı denetlenir. Gönderim etkinse SIEM ve yetki sağlayıcısı gerekir. | Güvensiz üretim ayarında başlangıç engellenir. Demo ve test profilleri bu sınırı temsil etmez. |
| Kimlik · PlatformGuard | Her platform API çağrısında Bearer JWT. RS256, yayıncı, hedef kitle, zaman, en çok 900 saniye ömür, firma, kişi, rol, aktör, jti, canlı kayıt ve iptal denetimi. Sertifika bağı TLS eşinden denetlenir. | Geçersiz kimlik reddedilir. Yetki kaynağı yoksa hizmet kapalı kalır. |
| İstek bütünlüğü · SignatureVerifier, PlatformJws | POST için X-Signature, tekil başlıklar, gövde uzunluğu, kodlama, JSON ve 12–80 karakterlik Idempotency-Key. Seçilebilir RS256 JWS imzası hedef kitleyi, firma ve aktörü, metodu, ham yolu, sorguyu, içerik türünü, anahtarı ve ham gövde özetini bağlar. Süre en çok 60 saniye. | İmzasız, bozuk, süresi geçmiş veya farklı aktöre ait veri işlenmez. Kuruma özgü doğrulayıcı ayrıca bağlanabilir. |
| Yetkilendirme · Access, RegistryAuthority | Platform kapsamı doğrulanmış kimlikten gelir. Yazma kilidi alındığında yetki ve süre yeniden denetlenir. Yerel kararlarda checker, işlem özeti ve approve/reject yönüne bağlı son 120 saniyelik MFA gerekir. | Oturum değişimi, iptal ve süresi geçmiş kanıt yazmayı durdurur. |
| Görev ayrılığı · ControlService, UnfreezeService | Maker finansal talep açar. Risk operasyonu durdurabilir ve yönetim değişikliği başlatır. Yerel değişiklik ve dondurma kaldırma için başlatıcıdan ayrı iki bağımsız onaycı, geçerli revizyon ve süre aranır. İstemci engeli maker ile sınırlıdır. | Öz onay, kişi tekrarı ve eski revizyon reddedilir. Yerel oylar Ripple yeter sayısını değiştirmez. |

</details>

<details>
<summary><strong>Bakiye, limit, anomali ve ağ kontrolleri</strong></summary>

| Katman ve uygulama noktası | Kontrol | Başarısızlıkta etki |
|---|---|---|
| Tekilleştirme ve eşzamanlılık · Ledger | Firma kilidi, işlem sınırı, aktör ve komut kapsamı, yük özeti ve benzersiz kayıtlar. Aynı anahtar ve aynı istek ilk yanıtı döndürür. Güncel durum ayrıca okunur. | Değişen içerik aynı anahtarla ikinci komut oluşturamaz. |
| Finansal politika ve bakiye | Yerel varlıkta atomik tamsayı, ücret, adres takma adı, teklif süresi ve revizyonu, sağlayıcı sürümü, bekleyen rezervler, işlem ve günlük limit, alt rezerv, sıcak/soğuk politika ve ağ uygunluğu denetlenir. | Bayat veya aynı sürümde çelişen bakiye harcanabilir kabul edilmez. |
| Durdurma ve rota | Firma dondurma, kapsamlı durdurma, adres ve istemci engeli, ağ ve varlık durumu, bekleyen varlık değişikliği, aynı platform ve ağda karşı moda kayıtlı iç rota, hedef adres ve rota revizyonu. | Yeni gönderim engellenir. Başlamış bir dış işlem geri alınamaz. |
| [Anomali motoru](custody-backend/ops/behavior.md) · BehaviorRisk | Talep ve gönderimde profil sürümü, aktör hızı, bölünmüş tutar, küçük seri, hedef geçmişi, medyan katı, medyan mutlak sapma ve dağılım değişimi kuralları. Kuralların uygulanması profile ve örnek sayısına bağlıdır. | Kesici ihlalde gönderim yapılmaz. Günlük kapanış etkinse eksik profil engeldir. Kurum verisiyle kalibrasyon gerekir. |
| Ağ sağlığı · NodeHealth | Düğüm yüksekliği, uç blok, veri yaşı, gelecekteki zaman, eşitleme ve gecikme toleransı. Üretimde gözlem zorunludur. | Tolerans içi gecikme uyarı verir. Eksik, geçersiz, bayat veya senkronize olmayan kaynak ilgili işlemi durdurur. |

</details>

<details>
<summary><strong>Vault gönderimi, makbuz ve kesinleşme</strong></summary>

| Katman | Uygulanan kontrol ve operatör aksiyonu |
|---|---|
| Gönderim kapısı | Gönderim varsayılan kapalıdır. Açıkken arşiv, aktör, komut özeti, süre, politika, rezerv ve risk kontrolleri yeniden çalışır. V27 ile hesap ve transferde etkin yerel varlığın firma, ağ, cüzdan modu ve domain bağı zorunludur. Adaptör imza ve POST öncesinde domain’i tekrar kontrol eder. |
| Ripple Policy | Onaycı ve sıra gereksinimleri sağlayıcıdan okunur. Sabit HTTPS kaynağı, izinli domain ve yollar, yönlendirme yasağı, süre ve boyut sınırı, katı JSON, kurumun imza doğrulaması ve tutarlılık kontrolü kullanılır. Politika okuması oy vermez. |
| Kayıp veya çelişkili makbuz | Dış yazmadan önce UNKNOWN ile birlikte komut özeti, domain ve deterministik request ID kaydedilir. Kayıp yanıtta yalnız doğrulanmış GET ile request ve intent okunur. Başarılı istek, doğru domain, kimlik ve yük aranır. Çelişkili makbuz kalıcı bekletmeye alınır. Eski bağsız kayıtta otomatik kurtarma yapılmaz. |
| Kesinleşme ve ret | 202 kabulü rezervi çözmez. Transfer için aynı komuta ait SETTLED ve ilerlemiş sürüm, cüzdan için ACTIVE gerekir. Ret için kesin gerçekleşmeme kanıtı aranır. UNKNOWN zaman aşımı yeniden gönderime veya rezervin bırakılmasına yol açmaz. |

</details>

<details>
<summary><strong>Kapanış, kanıtlar, kayıt güvenliği ve kurtarma</strong></summary>

| Katman | Uygulanan kontrol ve operatör aksiyonu |
|---|---|
| Günlük mutabakat | UTC gün sırası, açılış, borç, ücret, alacak ve kesim sürümü incelenir. Üretimde defter, sağlayıcı, zincir ve platform kanıtı gerekir. Bağlı iç transfer grubu tek işlemde mühürlenir. V28 PostgreSQL kısıtı karşı tarafı işlem sonunda denetler. Geçmiş tek taraflı sonuçta harcama bekletilir. |
| [Kanıt düzeltme](custody-backend/ops/credit-evidence.md) | V26 mühürsüz eski bozuk alacakları arşivler. Yeni biçim hatasını, komut özeti tekrarını ve bilinen hedef defter/sağlayıcı özeti tekrarını reddeder. Yetkili toplayıcı doğru kaydı ekler. Mühürlü geçmiş değişmez. Biçimi geçerli belgenin içeriği ayrıca doğrulanmalıdır. |
| Veritabanı · [çalışma rolü](custody-backend/ops/runtime-grants.sql) | RuntimeBoundary birincil sunucuyu, şema ve tablo izinlerini, ayrıcalıklı rolleri ve kritik tetikleyicileri denetler. Uygulama bağımsız kanıt yazamaz. Arşiv, makbuz ve kapanış kayıtlarında güncelleme ve silme sınırları vardır. |
| Olay köprüsü | Üretimde RabbitMQ sertifika ve ana makine doğrulaması, Kafka TLS ve platform başına konu ayrımı gerekir. Domain, olay tipi, kimlik, sıra, zarf ve boyut kontrol edilir. Gelen kayıt, iş ve çıkış kuyruğu atomiktir. Çakışan olay karantinaya alınır. Tüketici tekrarları tekilleştirir. |
| Denetim ve [saklama](custody-backend/ops/retention.md) | Denetim izi, arşiv makbuzu ve bağımsız imzalı saklama kanıtı kontrol edilir. Eksik zorunlu kanıt gönderimi durdurur. Depo kilidi ve WORM işletimi bağımsız kurum sorumluluğudur. |
| Alarm, hata ve [SIEM](custody-backend/ops/siem.md) | Sabit HTTPS alıcısı, istemci sertifikası, sınırlı alanlar, benzersiz teslim kimliği, alıcı makbuzu ve gecikmeli tekrar. Alarmın görüldü işareti kök engeli kaldırmaz. Bilinmeyen hata INTERNAL ile maskelenir. |
| Süreklilik | [HA](custody-backend/ops/ha.md), [yedek dönüşü](custody-backend/ops/recovery.md), [devralma](custody-backend/ops/failover.md) ve [ağ ayrışması](custody-backend/ops/partition.md) provalarında yazıcı kaybı, imzalı şifreli yedek, bütünlük ve tekrar göndermeden uzlaşma sınanır. Üretim RTO ve RPO kurum tatbikatında ölçülmelidir. |

</details>

### Hata kodları ve müdahale

Bir kod gördüğünüzde önce **kapsama**, sonra **aksiyona** bakın. Örneğin `NODE_STALE` ilgili ağdaki işlemleri durdurur. `NODE_LAG_WARNING` gecikmeyi bildirir ve tek başına işlemi durdurmaz.

| Aksiyon | Yapılacak işlem |
|---|---|
| `FIX_INPUT` · `REAUTHENTICATE` · `CHECK_ACCESS` | Sırasıyla girdiyi düzeltin, yeniden kimlik doğrulayın veya yetkiyi kontrol edin. |
| `READ_STATE` · `RECONCILE` | Güncel kaydı okuyun veya bağımsız kanıtla karşılaştırın. Sonucu belirsiz transferi yeniden göndermeyin. |
| `REVIEW` · `INVESTIGATE` · `QUARANTINE` | Kaydı inceleyin, alarmı araştırın veya ilgili olayı ayırın. |
| `BACKOFF` | Sınırlı otomatik deneme için bekleyin. |

[Hata sözlüğü](custody-backend/ops/errors.md) · [Kodların kaynağı](custody-backend/src/main/java/studio/custody/core/CustodyError.java)

<details>
<summary><strong>İstek ve kimlik</strong></summary>

| Kapsam | Kesici | Aksiyon | Kodlar |
|---|---|---|---|
| REQUEST | Evet | BACKOFF | `IDENTITY_UNAVAILABLE`, `SIGNATURE_VERIFIER_UNAVAILABLE`, `AUDIT_UNAVAILABLE`, `AUTHORITY_UNAVAILABLE`, `RECONCILIATION_OFFLINE`, `RECONCILIATION_COOLDOWN` |
| REQUEST | Evet | BACKOFF | `VAULT_OFFLINE`, `HOT_VAULT_OFFLINE`, `POLICY_UNAVAILABLE` |
| REQUEST | Evet | CHECK_ACCESS | `ROLE`, `TENANT`, `ROLE_REVOKED`, `NETWORK_DISABLED`, `HOT_DISABLED`, `CLIENT_NOT_ELIGIBLE` |
| REQUEST | Evet | CHECK_ACCESS | `CLIENT_BLOCKED` |
| REQUEST | Evet | FIX_INPUT | `AMBIGUOUS_HEADERS`, `INVALID_KEY`, `INVALID_LENGTH`, `UNSUPPORTED_ENCODING`, `JSON_ONLY`, `INVALID_JSON` |
| REQUEST | Evet | FIX_INPUT | `METHOD_NOT_ALLOWED`, `NOT_ACCEPTABLE`, `FIELDS`, `INVALID_CURSOR`, `INVALID_MODE`, `INVALID_TRANSFER` |
| REQUEST | Evet | FIX_INPUT | `DECISION`, `NOT_FOUND`, `NO_OPEN_ALERT` |
| REQUEST | Evet | READ_STATE | `NOT_FROZEN`, `REQUEST_EXISTS`, `KEY_CONFLICT`, `DUPLICATE_APPROVAL`, `STALE`, `WALLET_UNAVAILABLE` |
| REQUEST | Evet | REAUTHENTICATE | `TOKEN_REQUIRED`, `INVALID_IDENTITY`, `CERTIFICATE_BINDING`, `UNEXPECTED_CHALLENGE`, `MFA_REQUIRED`, `SIGNATURE_REQUIRED` |
| REQUEST | Evet | REAUTHENTICATE | `INVALID_SIGNATURE`, `SIGNER_MISMATCH` |

</details>

<details>
<summary><strong>İşlem, cüzdan ve platform</strong></summary>

| Kapsam | Kesici | Aksiyon | Kodlar |
|---|---|---|---|
| OPERATION | Evet | RECONCILE | `UNCONFIRMED`, `UNBOUND_RESULT`, `CONFLICTING_EVIDENCE`, `REJECTION_UNPROVEN`, `UNAVAILABLE`, `UNKNOWN` |
| OPERATION | Evet | REVIEW | `POLICY_UNVERIFIED`, `RIPPLE_DECISION_ONLY`, `SCOPE_STOPPED`, `ADDRESS_BLOCKED`, `APPROVALS`, `CHECKER` |
| OPERATION | Evet | REVIEW | `SELF_APPROVAL`, `MAKER_INACTIVE`, `INTEGRITY`, `LIMIT`, `VELOCITY`, `INSUFFICIENT` |
| OPERATION | Evet | REVIEW | `RESERVATIONS_EXCEED_BALANCE`, `BALANCE_UNVERIFIED`, `QUOTE_UNVERIFIED`, `QUOTE_CHANGED`, `POLICY_CHANGED`, `ANOMALY_CONFIG` |
| OPERATION | Evet | REVIEW | `ANOMALY_PROFILE_CHANGED`, `ANOMALY_ACTOR_RATE`, `ANOMALY_SPLIT`, `ANOMALY_NO_DESTINATION_HISTORY`, `ANOMALY_DESTINATION`, `ANOMALY_AMOUNT` |
| OPERATION | Evet | REVIEW | `ANOMALY_DEVIATION`, `ANOMALY_DRIFT`, `ANOMALY_SMALL_SERIES`, `AUDIT_MISSING`, `AUDIT_MISMATCH`, `AUDIT_NOT_ARCHIVED` |
| OPERATION | Evet | REVIEW | `RETENTION_UNVERIFIED`, `INTERNAL`, `REBALANCE_ROUTE` |
| PLATFORM | Evet | REVIEW | `FROZEN` |
| WALLET | Evet | RECONCILE | `BOOKS_DISABLED`, `BOOK_HOLD`, `BOOK_VERSION_CONFLICT`, `CUT_CONFLICT`, `SCOPE_REQUIRED`, `CLOSE_MISSING` |
| WALLET | Evet | RECONCILE | `BAD_EVIDENCE`, `UNRESOLVED`, `STALE_CLOSE`, `DEBIT_MISMATCH`, `BALANCE_MISMATCH` |
| WALLET | Evet | REVIEW | `RESERVE_FLOOR` |

</details>

<details>
<summary><strong>Varlık ve ağ</strong></summary>

| Kapsam | Kesici | Aksiyon | Kodlar |
|---|---|---|---|
| ASSET | Evet | RECONCILE | `INTENT_UNCONFIRMED`, `INTENT_UNKNOWN` |
| ASSET | Evet | REVIEW | `ASSET_NOT_CONFIGURED`, `ASSET_STATE`, `ASSET_IN_USE`, `ASSET_CHANGE_PENDING`, `ASSET_CLEARANCE_REQUIRED`, `ASSET_INTENT_OFFLINE` |
| NETWORK | Evet | REVIEW | `NODE_MISSING`, `NODE_STALE`, `NODE_INVALID`, `NODE_UNSYNCED` |

</details>

<details>
<summary><strong>Olay karantinası ve kesici olmayan uyarılar</strong></summary>

| Kapsam | Kesici | Aksiyon | Kodlar |
|---|---|---|---|
| EVENT | Evet | QUARANTINE | `SIZE`, `DOMAIN`, `CROSS_DOMAIN`, `UNROUTABLE_DOMAIN`, `SEQUENCE`, `SEQUENCE_CONFLICT` |
| EVENT | Evet | QUARANTINE | `ID_CONFLICT`, `UNKNOWN_TYPE`, `MALFORMED_EVENT`, `UUID`, `ARRAY`, `ENUM` |
| EVENT | Evet | QUARANTINE | `LEDGER_ID`, `TEXT`, `NUMBER` |
| MONITOR | Hayır | BACKOFF | `NO_ACK`, `TIMEOUT`, `INTERRUPTED`, `TRANSPORT` |
| MONITOR | Hayır | INVESTIGATE | `REVIEW_LEDGER`, `REVIEW_COMPLIANCE`, `REVIEW_POLICY`, `REVIEW_TRUST`, `REVIEW_QUARANTINE`, `QUARANTINE` |
| MONITOR | Hayır | INVESTIGATE | `ARCHIVE_DELAY`, `RETENTION_DELAY`, `OUTBOX_DELAY`, `UNKNOWN_TIMEOUT`, `BOOK_BREAK`, `ANOMALY` |
| MONITOR | Hayır | INVESTIGATE | `SIEM_POLL_FAILED`, `BALANCE_STALE`, `NODE_LAG_WARNING` |

</details>

### Ripple olayları ve yerel aksiyonlar

[1.43.11 olay listesi](custody-backend/src/main/resources/vault-1.43.11.json) ve [yönlendirme kuralları](custody-backend/src/main/java/studio/custody/events/VaultEvent.java) aşağıda birleştirilmiştir. RECONCILE ve REFRESH eşleşen UNKNOWN kaydının salt okunur sorgusunu öne alabilir. REFRESH hesap veya bakiye incelemesini kaydeder. REVIEW ve AUDIT denetim izi üretir. REVIEW_QUARANTINE ayrıca ilgili transfer sorgusunu öne alabilir. Hiçbir olay tek başına varlık göndermez.

<details>
<summary><strong>39 olay türünü ve tetiklenen aksiyonları göster</strong></summary>

| Aksiyon | Olay tipleri |
|---|---|
| `REFRESH_BALANCE` | BalancesUpdated |
| `RECONCILE_TRANSACTION` | TransactionCreated, TransactionDetected, TransactionUpdated |
| `RECONCILE_INTENT` | IntentCreated, IntentClosed, IntentExecuted, IntentUpdated |
| `RECONCILE_TRANSFER` | TransferUpdated |
| `REVIEW_QUARANTINE` | QuarantineApplied, QuarantineSkipped |
| `REFRESH_ACCOUNT` | AccountCreated, AccountUpdated, AddressCreated |
| `REVIEW_COMPLIANCE` | ComplianceConfigurationUpdated |
| `REVIEW_TRUST` | GenesisSucceeded, TrustedPublicKeyAdded, TrustedPublicKeyUpdated |
| `REVIEW_LEDGER` | LedgerCreated, LedgerUpdated |
| `REVIEW_POLICY` | SystemPropertySet |
| `AUDIT_CONFIGURATION` | BackupCreated, BackupUpdated, DomainCreated, DomainUpdated, EndpointCreated |
| `AUDIT_CONFIGURATION` | EndpointUpdated, ManifestCreated, ManifestUpdated, PolicyCreated, PolicyUpdated |
| `AUDIT_CONFIGURATION` | TickerCreated, TickerUpdated, UserCreated, UserUpdated, VaultCreated |
| `AUDIT_CONFIGURATION` | VaultKeyMaterialRewrapCompleted, VaultKeyMaterialRewrapFailed, VaultUpdated |

</details>

## Test kataloğu

**159 JUnit metodu** konuya göre gruplandı. Aşağıda bir test sınıfını açarak her senaryoda hangi işlemin yapıldığını ve hangi sonucun beklendiğini görebilirsiniz.

[Para hareketleri](#para-hareketleri-ve-mutabakat) · [Risk](#risk-ve-operasyon) · [Yetki](#kimlik-imza-ve-yetki) · [Denetim](#denetim-ve-dış-sistemler) · [Ripple](#ripple-bağlantısı) · [Panel](#panel-ve-bff)

Tekrarlı ve parametreli çalıştırmalar aynı satırda toplanır. `*Test` sınıfları birim ve bileşen testlerini, `*IT` sınıfları entegrasyon testlerini içerir. Depo kökünde `python3 verify-readme.py` ile katalogdaki adları kaynak kodla karşılaştırabilirsiniz. Testler için aşağıdaki komutları kullanın.

| Kapsam | Kök dizinden çalıştırma | Kabul ölçütü |
|---|---|---|
| Backend birim ve bileşen | `cd custody-backend && mvn -o -B test` | Test hatası veya beklenmeyen atlama yok |
| Backend tam kabul | `cd custody-backend && ./verify-local.sh` | Test ve IT sınıfları aynı koşuda geçer. Docker test imajları yerelde bulunmalıdır. |
| BFF | `cd custody-bff && mvn -o -B test` | Yerel HTTP ve statik kaynak sınırları doğrulanır |
| UI | `cd custody-ui && npm test` | Sayfa, rol, oturum ve güvenli gösterim kontrolleri geçer |

### Para hareketleri ve mutabakat

<details>
<summary><strong>Transfer gönderimi ve bakım · ProxyTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `onlyAmountChanges` | Sabit cüzdan kimliğiyle tutarı değiştir. | Cüzdan korunur, tutar 40 olur. |
| `lostReplyNeverResubmits` | Yanıt kaybından sonra işlemi yeniden işle ve bakiye sürümünü yükselt. Denemeyi 20 kez yinele. | İkinci talep yetersiz bakiye alır. Tek gönderim SETTLED olur. Bakiye sürüm güncellenince 503 yerine 200 döner. |
| `tamperingBlocked` | Onaylı kayıttaki tutarı değiştirip gönderimi dene. | İşlem engellenir, sağlayıcıya istek gitmez. |
| `maintenanceCannotSubmitWhenClockRollsBack` | Süre dolmadan bakım işini çalıştır. | İşlem READY kalır, gönderim yapılmaz. |
| `unknownQueuePagesWithoutSkippingOldCases` | 101 belirsiz işlemi imleçle iki sayfada sorgula. | İlk sayfa 100, ikincisi 1 kayıt döner. |
| `maintenanceWorksWithDispatchOff` | Gönderim kapalıyken 901 saniye sonra bakım çalıştır. | İki işlem EXPIRED olur, gönderim yapılmaz ve 100 birim kullanılabilir. |
| `noTimeoutReleaseAndOnlyBoundFinalNonExecution` | Belirsiz işlemi zaman aşımına bırakıp hatalı ve geçerli kesin ret kanıtlarını dene. | Geçersiz kanıtla 39 birim kullanılabilir. Geçerli ret tekrarlansa da tek kayıt oluşur ve bakiye 100 olur. |
| `frozen` | Gönderim öncesi firmayı dondur. | Gönderim engellenir. |

</details>

<details>
<summary><strong>Platform ve cüzdan türü ayrımı · MultiPlatformIT</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `sharedKeysAndIdentitiesRemainIsolatedAcrossBothModesAndRecovery` | İki firmada aynı kimlik ve anahtarlarla sıcak ve soğuk transferleri yanıt kaybından sonra kurtar. | Firmalar birbirinin kayıtlarına erişemez. Her işlem doğru sağlayıcıda tek gönderimle kesinleşir. |
| `feeInclusiveHotAndCombinedCeilings` | Ücret dahil sıcak işlem, günlük ve birleşik limitleri aş. | Üç durumda da 409 LIMIT döner. |
| `platformRevisionInvalidatesPreviouslyApprovedHotOrders` | Onaylı sıcak transferin platform revizyonunu değiştir. | Gönderim yapılmadan 409 STALE döner. |
| `auditSequenceDoesNotRevealOtherPlatforms` | Farklı platformların denetim kayıtlarını iç içe ekle. | Sorgulayan firma yalnız kendi kayıtlarını 2 ve 1 sıra numaralarıyla görür. |
| `missingHotRouteNeverUsesCold` | Sıcak sağlayıcı bağlantısını kaldırıp iki tür cüzdan açmayı dene. | Sıcak istek 503 döner ve kayıt bırakmaz. Soğuk istek çalışır. |
| `accountBindingRequiresBothPlatformAndWalletMode` | Sıcak cüzdanı soğuk, yabancı ve doğru Vault alanlarına bağla. | Yalnız aynı firmanın sıcak alanı kaydedilir. |
| `modeTamperingAndClientOverridesCannotReroute` | İstemciden firma ve tür belirtip saklanan türü değiştir. | İstemci müdahalesi 400, tutarsız kayıt sorgusu 409 döner. |
| `ordinaryTransfersCannotUseAnInternalAddressEvenWhenRegisteredAfterApproval` | Onaydan sonra adresi iç transfer rotasına kaydet ve normal transfer dene. | Yeni istek ve bekleyen gönderim REBALANCE_ROUTE ile engellenir. |
| `internalMoveRequiresAnOwnedOppositeWalletAndStableRoute` | Rotasız, yabancı hedefli, adres eklenmiş ve geçerli iç transferler oluştur. Onaydan sonra rotayı değiştir. | Geçersiz istekler reddedilir. Geçerli tekrar aynı PENDING kaydını verir, rota değişirse gönderim engellenir. |
| `bothWalletsRequireBoundCreditAndFourFeedCut` | Alacak ve dört kapanış kaynağını tamamla. Hedeften kapatıp geri al, kaynaktan kapatıp tekrarla. | Eksik kanıtla iki taraf da bekler. Geri alma iki kapanışı da siler. Başarıda ikisi birlikte mühürlenir ve cüzdan başına tek BOOK_MATCH oluşur. |

</details>

<details>
<summary><strong>Bakiye rezervasyonu ve günlük mutabakat · ReservationIT</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `earlyEventAndFailedSubmitKeepImmediateStatusQuery` | Erken olayla birlikte gönderim yanıtını kaybet. | UNKNOWN işlem hemen sorgulanabilir kalır. Tek gönderim sonrası 39 birim kullanılabilir. |
| `verifiedNoExecutionReleasesOnlyItsReservation` | İki rezervasyondan birinin gerçekleşmediğini doğrula. | Yalnız ilgili rezerv çözülür, kullanılabilir tutar 18’den 79’a çıkar ve tek ret kaydı oluşur. |
| `sameActorAndKeysAcrossFirmsStaySeparate` | Aynı kullanıcıyla iki firmada aynı anahtarları kullan. | İşlem kimlikleri farklıdır, yabancı erişim 404 döner. Bakiyeler 39 ve 69 olarak ayrılır. |
| `independentReservationsIncludeFeesAndNeverOverbook` | 50 birimlik eşzamanlı rezervasyonlar ardından 48 birimlik istek gönder. | İlk gruptan yalnız biri geçer. Ücretlerle toplam 100 ayrılır ve kullanılabilir bakiye sıfırlanır. |
| `revokedRolePreventsSubmission` | Gönderim öncesi talep sahibinin veya ikinci onaycının yetkisini kaldır. | 403 döner, sağlayıcıya gidilmez ve 39 birim kullanılabilir kalır. |
| `lostResponseReconcilesOnceFromCommittedState` | Yedi ağda yanıtı kaybet ve kalıcı kayıttan durumu sorgula. | Tek gönderimle UNKNOWN işlem SETTLED olur. Eski bakiye reddedilir, yeni gözlemde 39 birim görünür. |
| `dailyCloseBlocksBothStagesAndRequiresExactEvidence` | Kapanış kapsamı, kanıt ve bakiye hatalarını düzeltip risk yapılandırmasını değiştir. | Kapanış eksikliği talebi ve gönderimi engeller. Mutabakat sağlansa da eksik veya değişmiş risk profiliyle gönderilemez. |
| `dailyCloseMatchesSettlementsFeesAndCredits` | Belirsiz işlemi çöz, sürüm ve borç kaydını ücret ve alacaklarla eşleştir. | Hatalar giderilince beklenen 42 birimle tek BOOK_MATCH oluşur. Mühürlü kayıt değiştirilemez. |
| `fullCycleWithRiskAndBooks` | Yedi ağda risk profilli transfer sonrası 39 yerine 38 bildir. Farkı düzeltip hareketsiz günü kapat. | Transfer bir kez gönderilir. Fark tek BOOK_BREAK denetim kaydı üretir, iki gün de eşleşince bloke kalkar. |
| `checkerRefusalRestoresFundsWithoutSubmit` | Onaycı transferi reddettikten sonra yeniden karar vermeyi dene. | Gönderim yapılmaz, bakiye 100 olur ve sonraki karar STALE döner. |
| `dispatchParallelAcrossFirmsButOrderedWithinEach` | İki firmanın işlerini paralel dağıt ve geçersiz işçi ayarını dene. | Firmalar aynı anda çalışır, firma içi sıra korunur ve geçersiz yapılandırma reddedilir. |

</details>

<details>
<summary><strong>Varlık bakiyelerinin toplanması · AssetBalanceIT</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `groupsByPlatformNetworkAndModeWithoutCountingWalletTwice` | İki firma, iki ağ ve iki cüzdan türü için bakiyeleri bekleyen işlemlerle topla. | İlk firmada üç grup oluşur. İki sıcak BTC cüzdanından 17 birim ayrılır. Diğer firmanın 123 birimi ayrı kalır. |
| `staleMissingFutureAndOutdatedVersionsCannotInflateAvailableFunds` | Eksik, eski, ileri tarihli, düşük sürümlü ve rezervi yetersiz bakiyeleri birleştir. | Altı cüzdanın beşi sorunlu görünür. Rezerv 6 kalır, kullanılabilir bakiye ve gözlem zamanı boş döner. |

</details>

<details>
<summary><strong>İç transfer alacak kanıtlarının geçişi · CreditUpgradeIT</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `rejectMalformedCreditAndAllowVerifiedReplacement` | V26 geçişinde hatalı açık, geçerli ve mühürlü kanıtları taşıyıp yeni kanıt ekle. | Hatalı açık kayıt karantinaya alınır. Mühürlü ve geçerli kayıtlar korunur. Geçersiz ekleme ve silme reddedilir, geçerli yeni kanıt kabul edilir. |

</details>

<details>
<summary><strong>Önceki kapanışların sürüm geçişi · UpgradeIT</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `upgradeChecksPreviousSealedDays` | V12 üzerindeki iki kapalı günü doğru ve tutarsız sağlayıcı bakiyeleriyle yükselt. | Doğru veriyle geçiş tamamlanır. Tutarsızlıkta V14 üzerinde durur ve iki MATCH kaydı korunur. |

</details>

<details>
<summary><strong>Ripple politika süreci ve makbuzlar · RippleWorkflowTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `walletReceiptCannotFinalizeAndOnlyStatusCanProveRejection` | Cüzdan makbuzundan sonra kanıtsız ve kanıtlı ret işle. | Makbuzla UNKNOWN kalır. Yalnız doğrulanmış ret REJECTED yapar. |
| `policyWorkflowDoesNotWaitForProxyVotesAndReservesUntilFinality` | Transferi yerel onayla, gönder ve durum sorgula. | Yerel karar engellenir. READY işlem UNKNOWN üzerinden SETTLED olur, eski kayıtla tekrar gönderilemez. |
| `stopAfterCreationBlocksAllNewProviderWrites` | Cüzdan talebinden sonra Bitcoin ağını durdur. | Gönderim yapılmaz, politika sorgusu POLICY_UNAVAILABLE döner. |
| `independentClosingCannotMatchWithMissingWrongOrDuplicateEvidence` | Eksik, yinelenmiş ve bakiye farkı içeren kapanış kaynaklarını sırayla düzelt. | SOURCE_MISSING, BAD_EVIDENCE ve BALANCE_MISMATCH sonrasında MATCH alınır. |
| `managementOperatorsCannotBeBlockedByClientRule` | Risk operatörünü müşteri kuralıyla engellemeyi dene. | CLIENT_NOT_ELIGIBLE döner. |
| `receiptUnique` | İki cüzdan talebine aynı uzak makbuzu ver. | Tek makbuz kaydedilir, ikinci talep UNKNOWN kalır ve etkinleştirilemez. |
| `missingOrDifferentConfiguredDomainBlocksBeforeSending` | Farklı ve eksik Ripple alan adı yapılandırmasıyla gönderimi dene. | İşlem READY kalır, sağlayıcı çağrısı ve gönderim kaydı oluşmaz. |
| `lostReceiptRequiresBoundLookupBeforeStatusAndNeverResubmits` | Kaybolan makbuzu önce beklemede, sonra hazır olarak sorgula. | Beklemede durum sorgulanmaz. Doğru makbuz kaydedilir ve tek durum sorgusuyla yeniden göndermeden SETTLED olur. |
| `conflictingLookupPermanentlyHoldsReceipt` | Kayıp cüzdan makbuzu için çelişkili sonuçtan sonra doğru yanıtı dene. | İşlem blokede kalır. Tek gönderim ve tek makbuz okuması yapılır, durum sorgulanmaz. |
| `staleSnapshot` | Aynı sürümde çelişkili bakiyeler, sonra daha yeni sürüm sun. | Eski sürüm reddedilir, kullanılabilir bakiye gizlenir. Sürüm 2 ile 40 birim görünür. |

</details>

### Risk ve operasyon

<details>
<summary><strong>Davranışsal risk kuralları · BehaviorRiskTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `actorRateSeparatesIntakeFromDispatch` | Kullanıcı işlem hızını kabulde ve mevcut işlem kimliğiyle gönderimde ölç. | Kabulde hız sınırı aşılır. Gönderimde işlem kendisini saymaz, ek kesinleşmiş işlemler sınırı aşırır. |
| `walletAggregateIncludesFeesAndOtherActors` | Aynı cüzdanda farklı kullanıcı işlemlerini ve ücretleri topla. | 30 geçer, 31 kabulde ve gönderimde ANOMALY_SPLIT üretir. |
| `tenantNetworkAndWalletAreIsolated` | Başka firma, ağ ve cüzdana işlem geçmişi ekle. | 90 birimlik istek etkilenmez. |
| `settledOnlyMedianKeepsExactAtomicUnits` | Kesinleşmiş tutarlara eski ve belirsiz işlemler ekleyip medyan sınırını değiştir. | 50 ve ardından 52 geçer. 51 ve ardından 53 ANOMALY_AMOUNT üretir. |
| `pinnedProfileCannotChangeOrDisappearBetweenChecks` | İki kontrol arasında profil ekle, sürümünü veya içeriğini değiştir ve sil. | Aynı profil geçer, eski profil özeti ANOMALY_PROFILE_CHANGED üretir. |
| `configuredVelocityOnlyAppliesToSelectedFirmAndNetwork` | Hız kuralını tek firma ve ağda etkinleştir. | Yalnızca seçilen firmanın Bitcoin işlemi engellenir. |
| `robustMedianDeviationIsExactAndRepeatable` | Uç değer içeren geçmişte medyan mutlak sapma kontrolünü üç kez çalıştır. | 15 geçer, 16 iki aşamada da ANOMALY_DEVIATION üretir. |
| `zeroMadHasOneAtomicUnitFloorAndRequiresHistory` | Dört ve beş eşit tutarla sıfır sapmayı dene. | Dört örnekte 80 geçer. Beş örnekte 13 geçer, 14 engellenir. |
| `protectedDestinationRequiresExactPriorSettlement` | Geçmiş kaydı bulunmayan hedefi, ardından aynı adres ve farklı revizyonları dene. | Yabancı firma geçmişi yetmez. Yalnız eşleşen adres ve revizyon geçer. |
| `gradualIncreaseChecksExactCusumBoundaryAtBothStages` | Kademeli artışla birikimli sapmayı iki aşamada ölç. | Toplam 5 geçer, 6 ANOMALY_DRIFT üretir. |
| `normalFluctuationsResetDriftAndOldProfileCannotDispatch` | Yükseliş arasına düşük tutar ekleyip eski profil özetiyle tekrar dene. | Dalgalanma birikimi sıfırlar, eski profil engellenir. |
| `smallWithdrawalsUsePriorHourBoundaryAndDisjointBaseline` | Bir saat sınırındaki küçük çekimlere bekleyen ve kesinleşmiş kayıt ekle. | Bekleyen kayıt kabulü, kesinleşmiş ek kayıt gönderimi de engeller. Daha büyük tutarlar geçer. |
| `noSmallSeriesWithoutSufficientOlderBaseline` | Dört eski örnek ve üç yakın tarihli küçük çekimle değerlendirme yap. | Yetersiz geçmişle 10 birimlik istek engellenmez. |

</details>

<details>
<summary><strong>Alarmların saklanması ve firma ayrımı · AlertsTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `operationsAreDurableAndIsolated` | İki kez tarama yapıp başka firmadan ve yetkisiz kullanıcıdan erişimi, ardından tekrarlı onayı dene. | Beş alarm kaydedilir. Firma iki alarm görür, diğer firma göremez. Onay tek iz bırakır, işlem UNKNOWN kalır ve yoğunlukta acil alarm görünür. |

</details>

<details>
<summary><strong>Varlık yönetimi ve düğüm durumu · OperationsIT</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `lostReceiptNeverResubmitsAndRevisionAloneCannotRelease` | Kaybolan varlık makbuzunu sorgula, revizyonu artır ve sonuç kanıtı ekle. | Başka firma kaydı göremez. Tek gönderimle ACCEPTED alınır. Cüzdan yalnız sonuç kaydından sonra açılır. |
| `rejectStaleSyncAndRecheckBeforeExternalWrite` | Gönderimden önce geçersiz, senkronize olmayan, eski ve eksik düğüm verilerini dene. | Her durum kendi hata koduyla engellenir, dış çağrı yapılmaz ve denetim kaydında INTERNAL görünür. |
| `removalRequiresCurrentClearanceAndNoExposure` | Gerekli izin olmadan veya bekleyen işlem, belirsiz işlem ya da bakiye varken varlık kaldır. | İzin eksikliğinde ASSET_CLEARANCE_REQUIRED, açık riskte ASSET_IN_USE döner. |

</details>

<details>
<summary><strong>Dondurmanın kaldırılması · UnfreezeTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `requiresTwoCurrentCheckersAndReplaysOnce` | İsteği tekrarla, mükerrer oy ver ve ilk onaycının yetkisini kaldırıp geri getir. | İki geçerli onayla yalnız ilgili firma açılır. Aynı anahtar aynı yanıtı döndürür. |
| `renewedFreezeVoidsPendingVotes` | İlk onaydan sonra yeniden dondur. | Eski istek INVALIDATED olur, ikinci oy reddedilir. |
| `expiredRequestCannotEnableDispatch` | 901 saniyelik talebe oy ver ve yenisini aç. | Geç oy reddedilir, firma donuk kalır ve yeni istek beklemeye alınır. |
| `rejectionPreservesFreeze` | Yetkisiz istekten sonra yetkili talebi reddet ve yeniden onaylamayı dene. | Yetkisiz istek 403 alır. Ret sonrası onay geçmez ve dondurma korunur. |

</details>

<details>
<summary><strong>Hata kataloğu ve HTTP yanıtları · CustodyErrorTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `catalogAndRunbookAgree` | Hata kodlarını operasyon kılavuzuyla karşılaştır. | Satır sayısı, kapsam, işlem ve kesicilik eşleşir. Yalnız BACKOFF tekrar denenebilir. |
| `ambiguousResultsNeverRecommendResubmission` | Belirsiz sonuçları ve düğüm ile bakiye uyarılarını sınıflandır. | Belirsiz sonuçlar mutabakat gerektirir. Gecikme ve eski bakiye uyarıları kesmez, senkronizasyon ya da doğrulama eksikliği keser. |
| `unknownErrorsAndWarningsCannotBecomeUntrustedHttpMessages` | Gizli ayrıntılı istisnaları ve uyarıyı hata işleyicisine ilet. | Yanıt ayrıntı sızdırmadan 500 INTERNAL döner. |
| `mvcErrorsExposeOnlyCatalogFields` | Bozuk JSON ve limit ihlali gönder. | 400 INVALID_JSON ve 409 LIMIT döner. Limit kesicidir, inceleme gerektirir. |

</details>

<details>
<summary><strong>Operasyon sorguları · DeskQueriesTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
|---|---|---|
| `historyCanRead501stAndDoesNotExposeRawPayload` | Transfer geçmişinin son iki sayfasını, başka firma kaydını, alt çizgili olay adını ve boş geçmiş türlerini sorgular. | Son sayfada yalnız 501. kayıt görünür. Ham içerik ve başka firma verisi görünmez. Alt çizgi tek gerçek eşleşme verir. |
| `authorityAndInvalidScope` | Geçersiz tür, negatif sayfa, yüzde işareti, yetkisiz kullanıcı ve bilinmeyen rolle sorgu yapar. | Geçersiz sorgular reddedilir. Talep oluşturan kullanıcının ekranında onaylar bulunmaz. |
| `deskShowsProviderPolicyWithoutLocalThreshold` | İki firmaya ait verilerden tek firmanın operasyon özetini oluşturur. | Kendi olayı ve Ripple politikası görünür. Yerel sona erme alanı, ham içerik ve diğer firmanın kayıtları görünmez. |
| `neverInferFundsWhenHotSnapshotMissing` | Güncelliğini kaybetmiş sıcak cüzdan bakiyesiyle likidite görünümü üretir. | Kullanılabilir sıcak bakiye boş kalır ve güncel bakiye uyarısı gösterilir. |

</details>

### Kimlik, imza ve yetki

<details>
<summary><strong>JWT doğrulama · LocalJwtTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
|---|---|---|
| `validatesEphemeralIssuerAndRejectsOtherSigner` | Aynı JWT içeriğini iki farklı geçici RSA anahtarıyla imzalayıp ağ listesini ister. | Güvenilen anahtarla 204, diğer anahtarla 401 döner. |

</details>

<details>
<summary><strong>İstek ve sertifika kontrolleri · PlatformGuardTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
|---|---|---|
| `certificateBoundJwtMustMatchTlsPeer` | JWT sertifika özetini HTTP başlığıyla ve TLS istemci sertifikasıyla ayrı ayrı sınar. | Başlık tek başına yetmez. Eşleşen TLS sertifikası 200, eksik veya uyuşmayan kanıt 401 verir. |
| `tokenAlwaysRequired` | Ağ listesini önce belirteçsiz, sonra geçerli belirteçle ister. | İlk çağrı 401 ve gizli değer içermeyen ret olayı üretir. İkincisi doğru kimlikle 200 döner ve istek sonunda kimlik temizlenir. |
| `tokenAndAuthorityChecks` | Yayıncıyı, hedef kitleyi, düzenleme zamanını ve canlı yetki doğrulamasını değiştirir. | Geçersiz veya yetkisiz belirteç 401, doğrulayıcı yokluğu 503 verir. Denetleyiciye kimlik ulaşmaz. |
| `signedRequestKeepsRawBody` | POST yöntemini, ham yolu, sorguyu ve tekrar anahtarını kontrol edip doğrulayıcıdaki gövde kopyasını değiştirir. | Denetleyici özgün baytları alır ve istek 200 döner. |
| `noPostBypass` | Dört POST yolunda imzayı, doğrulayıcıyı ve imzalayan kimliğini değiştirir. | Eksik veya geçersiz imza 401, doğrulayıcı yokluğu 503, firma veya kullanıcı farkı 403 verir. Hiçbiri işlenmez. |
| `rejectsAmbiguousContent` | Çift imza başlığı, yinelenen JSON alanı ve 4097 baytlık gövde gönderir. | İlk ikisi 400, sonuncusu 413 döner. Kimlik oluşturulmaz. |
| `mfaIsBoundToDecision` | Karar kanıtını farklı işlem özeti, ret kararı, genel GET ve 121 saniyelik MFA ile dener. | Yalnızca belirtilen işlem ve onay için güncel MFA geçer. Eksik ve süresi geçmiş kanıtlar reddedilir. |

</details>

<details>
<summary><strong>Platform imzası · PlatformJwsTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
|---|---|---|
| `acceptsBothPinnedSigners` | İki firmanın isteklerini kendi kayıtlı anahtarlarıyla imzalar. | İki imza da doğru firma ve kullanıcıya bağlanır. |
| `bindsEveryField` | Hedef kitle, kullanıcı, firma, yöntem, yol, sorgu, içerik türü, tekrar anahtarı, gövde özeti ve ham gövdeyi sırayla değiştirir. | Her uyuşmazlıkta doğrulama başarısız olur. |
| `rejectsUntrustedAndExpiredProofs` | Hatalı anahtar, eksik veya bilinmeyen anahtar kimliği, bozuk imza, geçersiz zaman ve ek alan dener. | Hiçbirinde imzalayan kimliği döndürülmez. |
| `refusesSharedKeyAndDuplicateKid` | İki firma için aynı anahtar kimliğini veya aynı açık anahtarı tanımlar. | Doğrulayıcı yapılandırmayı reddeder. |
| `optInOnly` | Spring bağlamını varsayılan ayarlarla ve JWS açıkken kurar. | İmza doğrulayıcısı yalnızca açıkça etkinleştirildiğinde yüklenir. |

</details>

<details>
<summary><strong>Üretim ayarları · ProductionGuardTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
|---|---|---|
| `productionOnly` | Varsayılan profil ile yapılandırılmış prod profilini karşılaştırır. | Üretim denetimi yalnız prod bağlamında tek örnek olarak yüklenir. |
| `ambiguousProductionAliasAlwaysStopsStartup` | production profilini tek başına ve prod ile birlikte açar. | Her iki başlangıç da prod kullanılması uyarısıyla durur. |
| `missingPlatformBeansBlockStartup` | Canlı yetki ve imza doğrulama bileşenlerini sırayla eksik bırakır. | Başlangıç durur ve eksik bileşenin adı bildirilir. |
| `refusesIncompleteProduction` | Parametreli testte 20 farklı ayarla izolasyon, mutabakat, veri kaynağı, Flyway, TLS, JWT, gönderim, RabbitMQ veya Kafka denetimlerini ihlal eder. | Her ayarda başlangıç `Production control required` hatasıyla durur. |

</details>

<details>
<summary><strong>Yazma izni · WriteGrantTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
|---|---|---|
| `requireSamePersonLiveTokenAndFreshMfa` | Yazma öncesi kimliği, firmayı, süreyi, MFA yaşını ve canlı yetki servisini yeniden sınar. | Geçerli yetki kabul edilir. Eksik, farklı veya süresi geçmiş kimlik, eski MFA ve servis hatası yazmayı durdurur. Belirteç kimliği metne sızmaz. |

</details>

<details>
<summary><strong>Yazma yetkisi ve makbuz görünürlüğü · WriteAuthorityTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `revokedTokenBlocksWriteAndLateRevocationRollsBack` | Cüzdan yazımının farklı kontrollerinde tokenı iptal et ve makbuzu farklı kimliklerle sorgula. | 401 halinde üç tabloya da kayıt kalmaz. Başarıda birer kayıt oluşur. Sahip ve risk görevlisi makbuzu görür, sahiplik bilgisi eksikse talep sahibi göremez. |

</details>

<details>
<summary><strong>İmzalı HTTP sözleşmesi · SignedApiIT</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `signedColdAndHotTransfers` | Hatalı ve geçerli imzalarla sıcak ve soğuk cüzdan, transfer, mutabakat, dondurma, alarm, varlık ve iç transfer akışlarını çalıştır. | Hatalı imza 401 döner ve kayıt bırakmaz. İki transfer kesinleşir, tekrarlanan istekler aynı yanıtı alır. Rol görünürlüğü ve sözleşmedeki başarılı işlem kümesi doğrulanır. |

</details>

### Denetim ve dış sistemler

<details>
<summary><strong>Denetim bulgularının kabul senaryoları · AuditAcceptanceIT</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `resolutionMustRemainConsistentAcrossRevisions` | Varlık kaldırma sonucuyla çelişen etkin kaydın revizyonunu iki kez artır. | Her iki revizyonda da cüzdan oluşturma engellenir. |
| `holdAtDispatchWhenCheckerWithdrawnDuringWait` | Varlık talebi firma kilidini beklerken onaycı yetkisini kaldır. | Sağlayıcıya talep gitmez. |
| `unresolvedDailyCloseShouldHoldRemoval` | Bakiyesi sıfır fakat günlük kapanışı eksik cüzdanın varlığını kaldırmayı dene. | BOOK_HOLD uygulanır, sağlayıcıya kaldırma talebi gitmez. |
| `inconsistentBalanceShouldInvalidateDashboard` | 60 birim ayrılmışken 39 birim bakiye bildir. | Rezerv korunur, bakiye sorgusu engellenir ve panel kullanılabilir tutar göstermez. |
| `sameVersionShouldKeepLatestTimestamp` | Aynı sürümde 29 saniye eski gözlem gönder. | Panelde son gözlem zamanı geriye gitmez. |
| `transferMustRespectWithdrawnChecker` | Onaylı transfer kilit beklerken ikinci onaycının yetkisini kaldır. | Sağlayıcı transferi kabul etmez. |

</details>

<details>
<summary><strong>Çalışma yetkileri ve kalıcı denetim izi · ControlsIT</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `adminRoleCannotServeProduction` | Yönetici rolüyle çalışma ortamı denetimini başlat. | Başlangıç engellenir. |
| `identityAndRevocation` | Kimliği, rolü, kişiyi ve iki tokenın iptal durumunu değiştir. | Rol veya kişi uyuşmazlığı reddedilir. İlk tokenın iptali ikinciyi engellemez, kimlik devre dışıyken erişim kapanır. |
| `auditMustBeDurable` | Arşiv dosyası çakışmasını, saklama kanıtını ve kayıt değişikliklerini dene. | Çakışan dosya korunur, geçersiz kanıt engellenir. Eksik kanıt alarm oluşturur ve korunan kayıtlara müdahale reddedilir. |

</details>

<details>
<summary><strong>Arşiv makbuzu ve gönderim güvencesi · RetentionVerifierTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `independentSignatureBindsAllFieldsAndSupportsRotation` | İmzalı saklama kaydının alanlarını, anahtarını ve imza biçimini değiştir. Anahtarı emekliye ayır. | Geçerli imza kabul edilir. Değişiklikler, eski anahtar ve eksik ya da yinelenmiş anahtar yapılandırması reddedilir. |
| `noUnprotectedDispatch` | Koruma bağımlılıkları olmadan gönderimi etkinleştir. | Başlangıç doğrulaması hata verir. |

</details>

<details>
<summary><strong>SIEM teslimatı · SiemDeliveryTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `fixedTargetAndBoundAck` | Hedef URL, istek anahtarı ve çeşitli teslim onaylarını dene. | Uygunsuz URL ve eksik, çift veya yanlış onay reddedilir. Doğru kimlikli 204 kabul edilir. |
| `retriesWithSameKeyAndRedactsTransportFailure` | Zaman aşımı, eksik onay ve başarıyı aynı kimlikle çalıştır. | Hassas ayrıntı saklanmaz. En az 5 ve 10 saniye beklemeden sonra tek teslim kaydı oluşur. |
| `staleOwnerCannotUndoConfirmedDelivery` | Eski işçi beklerken ikinci işçiye teslimatı tamamlat. | Eski olumsuz sonuç onaylı teslimatı geri alamaz. |

</details>

<details>
<summary><strong>Karşılıklı TLS ve teslim makbuzu · SiemTlsIT</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `mutualTlsAndBoundReceipt` | Hatalı güven deposu, güvenilmeyen istemci ve eksik onay sonrası teslimatı tekrar dene. | İlk iki istek alıcıya ulaşmaz. Son iki istek aynı kimlikle yalnız izinli alanları taşır, tek teslim kaydı oluşur ve operasyon alarmı açık kalır. |

</details>

<details>
<summary><strong>Eşzamanlı istekler ve olay aktarımı · BrokerIT</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
| --- | --- | --- |
| `simultaneousRequests` | Aynı anahtarla sekiz paralel cüzdan isteği gönder. | Tek işlem kaydedilir ve tüm istekler aynı kimliği alır. |
| `allVaultEventsKeepOriginalBytesAndQuarantineConflicts` | 39 Vault olay tipini ve çakışan iletileri RabbitMQ üzerinden gönder. | Özgün baytlar doğru Kafka konusuna sırayla ulaşır. Tip ve aksiyonlar eşleşir, reddedilen iletiler karantinaya alınır. |

</details>

<details>
<summary><strong>Olay teslimi · EventBridgeTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
|---|---|---|
| `noDefaultRouteAndNoCrossPlatformRetry` | Eksik veya ayrılmış Kafka hedefiyle olay alır. Geçerli rotada zaman aşımından sonra firmayı ve hedefi değiştirmeyi dener. | Geçersiz rota karantinaya gider. Hedef paylaşılamaz veya değiştirilemez. Yalnız izole aktarıcı özgün baytları ilk hedefe gönderir. |
| `legacyAndMismatchedBodiesAreNeverSentByIsolatedRelay` | Eski biçimli kayıt ve sonradan domain bilgisi değiştirilmiş gövdeyi izole aktarıcıya verir. | İki durumda da yayın sayısı sıfırdır. |
| `oneTopicUnmodifiedBytesAndDistinctEffects` | Hesap ve transfer olaylarını alıp ilkini yineler. | İki ayrı iş kaydı oluşur. Özgün baytlar domain anahtarıyla aynı Kafka konusuna sırayla birer kez gider. |
| `reviewIsDomainScopedAndAtomic` | Aynı karantina olayını iki kez işler. | Yalnız ilgili firmanın tek inceleme kaydı oluşur ve özgün olay bir kez yayımlanır. |
| `retryKeepsHeadAndBytesAcrossRestart` | İlk gönderimi zaman aşımına uğratıp yeni aktarıcı örnekleriyle bekleme sınırını sınar. | 1999 ms anında gönderim olmaz. 2000 ms anında sırayla iki özgün gövde iletilir ve tekrar gönderilmez. |
| `invalidConflictAndCrossDomainQuarantined` | Kimlik veya sıra çakışması, bilinmeyen tip, yabancı domain, eksik alan, yinelenen anahtar ve bozuk içerik dener. | Sekiz kayıt karantinaya gider. Giriş, çıkış ve iş tablolarında yalnız ilk geçerli olay kalır. |
| `lateUniqueIsDelivered` | 10 numaralı olaydan sonra benzersiz 9 numaralı olayı alır. | Geç gelen olay saklanır ve değişmeden yayımlanır. |
| `noPartialAdmissionIfLastWriteFails` | Çıkış tablosunu kaldırıp olay alır. | Yazma hatası oluşur. Giriş ve iş kayıtları geri alınır. |
| `concurrentInboxRedelivery` | Aynı olayı dört iş parçacığında 12 kez teslim eder. | Tek kabul, tek iş ve tek çıkış kaydı oluşur. Karantinaya kayıt düşmez. |
| `allReferenceEventTypesPreserveTheEnvelope` | Vault 1.43.11 referansındaki 39 tür için örnek olay üretip yayımlar. | Her gövde aynı konuya değişmeden gider. 39 iş kaydı oluşur. Adresin hesap referansı ve transferin son sıra numarası eşleşir. |

</details>

### Ripple bağlantısı

<details>
<summary><strong>Güvenilir politika sorguları · PolicyTransportTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
|---|---|---|
| `bindsRoutesToServerManagedIdentifiers` | Sunucunun bağladığı istek, domain ve politika kimlikleriyle izinli ve izinsiz yolları sınar. | Bağlı istek, aday listesi ve izinli politika okunabilir. Farklı kimlik, izinsiz domain, sorgu eki, onay yolu ve başka sunucu reddedilir. |
| `originMustBeBareHttps` | HTTP, kullanıcı bilgisi, yol veya sorgu içeren sunucu adresleriyle bağlantı katmanını kurar. | Her adres yapılandırma hatası verir. |

</details>

<details>
<summary><strong>Onay adımları · Ripple143PolicyReaderTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
|---|---|---|
| `freshWorkflowReadAndAggregateCandidates` | İstek, intent, politika, aday listesi ve yeniden intent okur. Ardından politika sürümünü değiştirir. | Açık adımda gereken üç onay, verilmiş oy ve tek aday görünür. Bileşik kural tek sayıya indirgenmez. Ham istek ve imza gizlenir. Sürüm farkı reddedilir. |
| `terminalIntentDoesNotRequestCandidates` | Süresi dolmuş intent okur. | Aday çağrısı yapılmaz ve liste boş döner. |
| `processingHasNoImpliedApprovals` | Henüz intent üretmemiş işlenen isteği okur. | Yalnız bir okuma yapılır ve durum `PROCESSING` olur. |
| `rejectUnknownDomainBeforeReads` | İzin listesi dışında bir bağ ve yabancı domaine yönelten istek dener. | Bağ reddedilir. Yabancı intent için ilk istek okumasından sonra çağrı yapılmaz. |
| `rejectForeignUsersAndMalformedQuorums` | Başka domaine ait adayı ve sıfır onay gerektiren kuralı ayrı ayrı sunar. | Her ikisinde de politika okuması durur. |
| `decisionDomainAndRejectionAreChecked` | Ret kararı okur ve ardından kararı verenin domainini değiştirir. | İşlem ve onaycı reddedilmiş görünür, aday kalmaz. Yabancı karar sahibi kabul edilmez. |
| `rejectOversizedWorkflows` | 33 kurallı politika sunar. | Okuyucu iş akışını reddeder. |
| `rejectChangedIntent` | İkinci okumada intent durumunu değiştirir. | Tutarsız anlık görünüm döndürülmez. |
| `openWithoutProgress` | İlerleme alanı bulunmayan açık intent okur. | Durum açık kalır ve uygun bir aday gösterilir. |

</details>

<details>
<summary><strong>Hesap, emir ve makbuz kurtarma · Vault143Test</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
|---|---|---|
| `explicitModeMustMatchTrustedBinding` | Sıcak hesap ve transfer komutlarını uyumlu, eksik ve çelişkili cüzdan türleriyle eşler. | Uyumlu komut doğru hesap ve kasayı kullanır. Sıcak bağlantıda eksik tür ve soğuk bağlantıda sıcak tür reddedilir. |
| `createsColdAccountWithExplicitKeyStrategyAndLedgerList` | Soğuk hesap açma komutunu Vault biçimine dönüştürür. | Hesap ve kasa kimlikleri, `ledgerIds` listesi, VaultHard stratejisi, Locked durumu ve özel özellikler üretilir. Tekil ledgerId bulunmaz. |
| `transferBindsAddressAndAtomicAmount` | 100 atomik birim ve en fazla 3 birim ücretle transfer emri üretir. | Emir kimliği UUID biçimindedir. Adres, tutar, ücret tavanı, Medium önceliği, hesap ve varlık kimlikleri korunur. |
| `invalidAndAmbiguousCommandsFailClosed` | Farklı firma, değiştirilmiş gövde, sıfır tutar, yanlış cüzdan, çift tutar alanı ve uyumsuz tür dener. | Her komut dönüştürme aşamasında reddedilir. |
| `amountPrecisionAndSeparateReservationFields` | Büyük tam sayılı bakiye okur. Domain, varlık kimliği, sayı biçimi, rezerv işareti ve JSON sonunu değiştirir. | Toplam ve rezerv hassasiyeti korunur. Kullanılabilir değer −1, karantina sıfırdır. Bozuk örnekler reddedilir. |
| `intentResponseRequiresMatchingHeaderAndBody` | 202 ve 200 yanıtlarını, eşleşen ve farklı istek kimliklerini dener. | Yalnızca 202 ve eşleşen kimlik makbuz olarak kabul edilir. |
| `signedIntentEnvelopesAreBoundAndExpire` | Hesap ve transfer için kullanıcı ve sistem imzalı zarflar üretir. Eski bir komut dener. | Hedef domain, istek kimliği ve komut türü eşleşir. Yazar ve imza yalnız kullanıcı modunda yer alır. Eski komut reddedilir. |
| `recoveryChecksDomainAndPayloadWithoutSigning` | Farklı domain ile gönderimi, yanlış 202 başlığını, geçerli iki GET yanıtını ve bozuk intent yükünü dene. | Yanlış rotada kimlik bilgisi alınmaz. Çelişki ayrılır. Doğru istek ve yükle süresi geçmiş ilk komut yeniden imzalanmadan okunur. |

</details>

### Panel ve BFF

<details>
<summary><strong>BFF istekleri · GatewayTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
|---|---|---|
| `signedBytesAndKeyStayStableOnExplicitReplay` | Varlık ekleme isteğini aynı tekrar anahtarıyla iki kez gönderir. | İki çağrının yolu, kimliği, imzası, anahtarı, gövdesi ve yanıtı aynıdır. Çerez iletilmez. |
| `riskRoutesAndNoBrowserIdentity` | Sahte firma çereziyle özeti okur. Alarm teyidi ve mutabakat gönderir. | Üç çağrı da sunucunun risk kimliğini kullanır. Tarayıcı çerezi backend’e taşınmaz. |
| `deniesInvalidInputsWithoutContactingBackend` | Eksik kaynak, sahte yetki, çift anahtar, geçersiz tür, sorgu, sunucu, bozuk veya büyük JSON ve yasak yol dener. | Uygun 4xx yanıtı döner. Backend’e çağrı gitmez. |
| `preservesKnownErrorsButRedactsDiagnosticsAndNeverResubmits` | Backend’den 409, 500 ve boyut sınırını aşan başarılı yanıt döndürür. | Bilinen hata kodu korunur, gizli ayrıntılar kaldırılır. 500 için `BFF_RESULT_UNKNOWN`, büyük yanıt için de 502 döner. Otomatik tekrar yapılmaz. |
| `noImplicitProductionIdentity` | Üretimde eksik yapılandırma, oturumsuz istek, yetki alamayan oturum, HTTP adresi ve boş demo sırrı dener. | İlk üçü sırasıyla 503, 401 ve 403 döner. Backend aranmaz. Geçersiz ayarlar reddedilir. |
| `deskReadBoundariesAndDemoIsolation` | Orion adına beş izinli okuma yapıp hatalı sayfa, yol, kimlik ve demo başlıkları dener. | Yalnız beş okuma Orion risk kimliğiyle iletilir. Bilinmeyen platform 403, çift başlık 400 verir. |
| `decisionsRequireIndependentCheckerAndSignedChallenge` | Transfer ve varlık kararlarını, kilit açma ve değişiklik kararlarını farklı onaycılarla sınar. | İlk iki yol 404 verir. Diğerlerinde eksik onaycı 403, geçersiz karar 400 verir. Dört geçerli çağrı ilgili onaycı kimliği ve imzasıyla gider. |
| `productionDeniesDemoOverridesAndReauthorizesOnReplay` | Üretimde demo başlıkları gönderir ve aynı dondurma isteğini yetki kaldırıldıktan sonra yineler. | Demo başlıkları reddedilir. İki yetki kontrolünden yalnız ilki backend’e ulaşır. |
| `controlsRequireExactFieldsAndMaskCommands` | Dondurma, açma talebi, cüzdan, vaka, durdurma ve değişiklik komutlarını geçerli alanlarla ve firma dayatarak gönderir. | Cüzdan talebi maker, diğerleri risk rolüyle gider. Hassas gövde gizlenir ve firma dayatması 400 döner. |
| `platformSwitchBlocksWritesAndBoundReadsBeforeNetwork` | Dondurma, makbuz ve politika çağrılarında beklenen platform başlığını eksik, farklı, çift veya doğru gönderir. | Eksik ve farklı başlık 403, çift başlık 400 döner. Yalnız eşleşen Orion istekleri iletilir. |
| `bookCheckIsRiskBoundAndRedacted` | Cüzdan mutabakatını doğru platformla, başka platformla ve gövdeye firma ekleyerek çağırır. | İlk istek risk rolüyle gider. Yanıtta cüzdan görünür, özel içerik gizlenir. Diğerleri 403 ve 400 alır. |
| `sessionScopedMakerViews` | İki ayrı maker oturumuyla özet ve operasyon ekranını okur. | Aynı oturumda iki ekranın kapsamı aynıdır. Ayrı oturumların kapsamı farklıdır. |

</details>

<details>
<summary><strong>Statik dosyalar · StaticBoundaryTest</strong></summary>

| Test metodu | Aksiyon | Beklenen sonuç |
|---|---|---|
| `uiAndDisabledApiShareTheSameOrigin` | Backend bağlantısı kapalıyken yerel HTTP sunucusundan ana sayfayı, derlenmiş dosyaları, kaynakları ve API yollarını ister. | Sayfa, JavaScript ve CSS 200 döner. Bağlantı politikası aynı kaynağı zorunlu tutar. Kaynaklar ve doğrudan API 404, kapalı BFF 503 verir. |

</details>

<details>
<summary><strong>Arayüz kontrolleri · custody-ui/checks.cjs</strong></summary>

Bu betik Node.js içinde React bileşenlerini ve uygulama kodunu çalıştırır. Satırlar aynı betiğin kontrol ettiği işlevleri gösterir. Ağ ve belge nesneleri test sırasında taklit edilir.

| Test metodu | Aksiyon | Beklenen sonuç |
|---|---|---|
| `render` | Sayfa sırasındaki tüm ekranları betik etiketi ve 400 onay içeren örnek kayıtla oluşturur. | Her sayfa içerik üretir. Ham betik etiketi ve onay ekranındaki yapay sayı görünmez. |
| `translated` | Özetleri, durumları, kimliği, backend hata kodlarını, olay türlerini ve olay aksiyonlarını çevirir. | Örnek Türkçe metinler eşleşir. Kimlik değişmez. Listelenen hata ve olay kodları ham değerlerinden farklı gösterilir. |
| `badge` | Tanımsız durum kodu verir. | Ham kod etikette görünmez. |
| `allowedPages` | Maker ve checker rollerinin menülerini karşılaştırır. | Maker cüzdan, bakiye, varlık ve makbuzları görür. Checker yalnız onay ve makbuzları görür. |
| `tableActions` | Maker ve risk rollerinin cüzdan işlemlerini karşılaştırır. | Cüzdan oluşturma yalnız maker görünümünde sunulur. |
| `workspace` | Checker rolüyle onay alanını oluşturur. | Ripple metni görünmez. |
| `caseQueue` | Aynı vaka için önce kapalı, ardından açık kayıt verir. | Vaka açık kuyruğa eklenmez. |
| `currentHeaders` | Atlas için istek başlıklarını üretir. | `X-Expected-Platform` değeri atlas olur. |
| `sameSession` | Aynı veriyi ve rolü, oturum kapsamı veya platformu değişen verileri karşılaştırır. | Yalnız üç alan da aynıysa oturum eşleşir. |
| `policyMarkup` | On durum, kişi ve grup adları, açık adaylar, bilinen ve eksik eşikler ile geçersiz durum dener. | Geçerli durumlar gösterilir. HTML özel karakterleri kaçırılır, eşik 3 veya Belirtilmedi görünür, karar düğmesi yoktur. Geçersiz durum hata verir. |
| `refreshReceipts` | Kaydedilmiş talebi başka platformda, özgün platformda, yeni oturumda ve süre dolduktan sonra sorgular. | Yalnız özgün bağlamda makbuz görünür. Doğru kimlikle yapılan çağrıda önbellek kapalıdır. |
| `load` | Maker ve checker yanıtlarını oluşturup son yüklemede operasyon oturum kapsamını değiştirir. | Maker cüzdan oluşturmayı görür, anomali menüsünü görmez. Checker Türkçe sıcak cüzdan hedefini görür. Kapsam uyuşmazlığında işlemler kapanır ve önceki içerik temizlenir. |

</details>

### Kabul provaları

Bu JUnit metotları varsayılan Test ve IT desenleri dışında çalışır. İlgili betikler [ops](custody-backend/ops/) dizinindedir.

<details>
<summary><strong>Yük, kalibrasyon, olay örnekleri ve kurtarma senaryoları</strong></summary>

| Sınıf ve test metodu | Aksiyon | Beklenen sonuç |
|---|---|---|
| DrillSchema · `migrateDisposableDatabase` | İzole veritabanında Flyway geçişlerini uygula ve doğrula. | Bekleyen sürüm kalmaz. |
| HaDrill · `surviveLostWriter` | İki çalışan başlat ve makbuzdan hemen sonra yazıcıyı durdur. | Bağımsız kanıt tamamlanmadan gönderim yapılmaz. Tek gönderim ve durum sorgusuyla 39 birim kalır. |
| RecoveryDrill · `prepare` | Sentetik sağlayıcıda ilk yanıtı kaybet ve yedek öncesi kaydı incele. | Bir gönderim vardır, durum UNKNOWN kalır. |
| RecoveryDrill · `reconcile` | Geri yüklenmiş veritabanındaki belirsiz işlemi makbuzla uzlaştır. | Yeni gönderim olmadan SETTLED ve 39 birim görülür. |
| DrArchiveDrill · `archive` | Arşiv dışa aktarımını en çok on tur çalıştır. | Makbuzu eksik denetim kaydı kalmaz. |
| CapacityDrill · `reservationContention` | Aynı anahtarlar ve limit altında eşzamanlı rezervasyon dene. | Cüzdan başına on özgün kabul, üç ret ve tutarlı tekrar görülür. Ölçümlü turda p95 en çok 500 ms, p99 en çok 1000 ms, hız en az 20 ve bellek en çok 512 MiB olmalıdır. |
| CalibrationDrill · `measure` | Etiketli işlem örneklerini kalıcı komut yazmadan değerlendir. | Yerleşik örneklerde 6 doğru alarm, 2 doğru normal, 1 yanlış alarm ve 1 kaçırma ölçülür. Gerçek veri performansı ayrıca ölçülmelidir. |
| SampleReplayDrill · `offlineSamples` | Çevrimdışı olay örneklerini beklenen aksiyonlarla tekrar oynat. | 39 eşleme, değişmeyen gövde ve boş karantina doğrulanır. Hatalı eşleme testi durdurur. |

</details>

[Başa dön](#custody-platform)
