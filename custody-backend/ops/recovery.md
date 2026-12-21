# Saklama proxy'si için kurtarma

## Yerel kabul testi

Backend kökünde Java 21, Maven çevrimdışı önbelleği, Docker Compose, önceden indirilen postgres:16-alpine, Bash, OpenSSL CMS, shasum ve tar gerekir. 127.0.0.1 üzerindeki 35432 portunu diğer testlerle paylaşmayın.

```sh
./ops/verify-recovery.sh
```

Prova geçici anahtar ve sentetik veri kullanır. Kaynak küme kapanınca aynı portta farklı bir PostgreSQL kümesi açılır. Önce değiştirilmiş kopyanın reddi, sonra imzalı yedeğin geri yüklenmesi sınanır. public şemasında boş tablolar dahil sıralı satırlar ve dizilerin last_value, is_called bilgisi SHA-256 ile karşılaştırılır. AuditArchive tarafından yazılan her makbuzun JSON dosyası doğrulanır. Bekleyen outbox, ham inbox, rezervasyon, audit değişiklik engeli ve UNKNOWN emrinin ikinci JVM'de tekrar gönderilmeden sonuçlanması kontrol edilir.

Yalnız prova için üst sınırlar 300 saniye yedek yaşı ve 180 saniye kurtarma süresidir. Süre kaynak kapatılmadan hemen önce başlar ve JVM mutabakatından sonra biter. Bunlar onaylanmış hizmet hedefleri değildir. DR_RPO_SECONDS ve DR_RTO_SECONDS ile değiştirilebilir. Sıfır dışında çıkışta kabulü durdurun. İş kaydına tarih, Git revizyonu, JAR SHA-256, PostgreSQL imaj kimliği, ölçülen süreler ve test sonucunu ekleyin. Anahtar, bağlantı dizesi veya işlem verisi kaydetmeyin.

## Ayrık yedek

1. Yetkili DBA, bakım penceresinde API yazmalarını, zamanlayıcıları ve broker tüketicilerini tüm düğümlerde durdurur. Aktif işleri boşaltır. Arşivleyici son makbuzu yazdıktan sonra onu da durdurur. Dış sistemlerin son güvenilir sıra numaralarını ve zamanı ayrıca kaydeder. DR_QUIESCED operatör beyanıdır. Snapshot karşılaştırması geçici yazmaları yakalamayabilir.
2. Güvenilir, şifreli geçici disk üzerinde TMPDIR seçin. Kaynağa yerel PostgreSQL istemcileri ve salt okuma hesabı ile bağlanın. Hesap tüm uygulama tablo ve dizilerini okuyabilmeli, pg_control_system() çalıştırabilmelidir. DR_TEST_PROJECT tanımsız kalmalı. PGHOST için korunan yerel soket dizini, PGUSER için ayrı rol ve gerektiğinde 0600 izinli PGPASSFILE kullanın. Parola veya özel anahtar içeriğini komut satırına koymayın. Kabuk izlemeyi kapatın.
3. Güvenilir alıcı RSA sertifikasını önceden doğrulayın. İmza anahtarı ve kurtarma özel anahtarı farklı yetkililerde tutulur. Kopya hedefi yeni dizin olmalıdır. Aşağıdaki yollar örnektir.

```sh
DR_QUIESCED=yes PGDATABASE=custody ./ops/dr.sh backup \
  /offline/set-001 /mnt/audit /trusted/recovery-cert.pem /protected/sign.pem
```

Yedek, PostgreSQL özel biçim dökümü ve makbuz dosyalarını OpenSSL CMS ile şifreler ve şifreli dosyayı ayrı imzalar. Başarılı çıkıştan sonra iki dosyayı birlikte değiştirilemez ortama alın. Ortamı çevrimdışı tutun. Saklama kilidi, imza doğrulama anahtarının güvenilir kaynağı ve kopyanın farklı sahada erişilebilirliği kurum sorumluluğundadır. Geçici açık dosyalar kapanışta silinir. Ani kesintide kalıntı ihtimali için geçici diski ayrıca koruyun.

## Kurtarma ve geri dönüş

1. Birincili ve tüm dış çıkışları izole edin. İkinci yetkili imzalı sürüm kaydını, olay saatini, hedef kimliğini ve son onaylı kurtarma noktasını doğrular. Ayrı güvenilir kümede aynı PostgreSQL ana sürümünü ve boş template0 tabanlı veritabanını hazırlayın. Uygulama rollerine erişim vermeyin. Ayrı şema sahibiyle bağlanın. Arşiv hedefi yeni dizin olmalı.
2. Kurumun onaylı pozitif saniye sınırlarını DR_RPO_SECONDS ve DR_RTO_SECONDS olarak dışa aktarın. PGHOST ve PGUSER değerlerini yeni hedefe ayarlayın. Doğrulama anahtarını yedek ortamından almayın.

```sh
DR_QUIESCED=yes PGDATABASE=restored DR_CONFIRM_TARGET=RESTORE:restored \
  ./ops/dr.sh restore /offline/set-001 /mnt/recovered-audit \
  /protected/recovery-key.pem /trusted/sign-public.pem
```

3. Araç imzayı açmadan önce doğrular. Kaynakla aynı küme kimliğini veya dolu hedefi engeller. Geri yüklemede eski sahip ve izinleri taşımaz. Başarıdan sonra roller ve ops/runtime-grants.sql ayrı uygulanır. Arşiv üzerinde değişmezlik ve uygulama erişimini tekrar sınayın. Geçen süre yalnız aracın süresidir. Olay başlangıcından tam hizmete kadar geçen süreyi ayrıca ölçün.
4. Yedekten sonra Vault'ta tamamlanan bir gönderim yerelde READY görünebilir. Tüm açık ve eksik işlemleri, bakiyeleri, iptal edilen tokenları ve donmuş firmaları bağımsız kayıtlarla eşleştirin. RabbitMQ kayıplarını, Kafka tüketici konumlarını ve tekrarları olay kimliğiyle inceleyin. Belirsiz gönderimi yeniden yollamayın. Açıklanamayan farkta trafiği kapalı tutun. İki yetkili onayından sonra önce okuma trafiğini, sonra tüketicileri ve mutabakatı, son olarak yazmayı ve gönderimi açın.
5. Hata, süre aşımı, eksik makbuz veya imza uyuşmazlığında nöbetçiyi uyarın. Hedef dolmuş olabilir. İzole edin, kanıtı koruyun, yeni boş hedefte yeniden deneyin. Önceki ortama dönüş için tek yazıcı olduğunu ve ayrışma olmadığını kanıtlayın. Teyit edilemiyorsa iki ortamda da yazmayı durdurun.

Yedek yaşı yedek başlangıcı ile kurtarma komutu başlangıcı arasındadır. Saatler eşzamanlı olmalıdır. Bu ölçüm gerçek işlem kaybını belirlemez. Son doğrulanmış kopya yaşı sınırı aşınca bağımsız izleme alarm üretmelidir. Araç sürekli WAL arşivlemesi, zaman noktasına dönüş, broker veya Vault/Luna yedeği ve ikinci saha geçişi sağlamaz. Bunların süreleri gerçek altyapıda ayrı prova gerektirir.
