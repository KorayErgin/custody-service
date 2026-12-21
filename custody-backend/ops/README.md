# Proxy işletim ve sürüm geçişi

0.11 için [zorunlu üretim kontrolleri ve geçiş](assurance.md) geçerlidir.

Bu işlemler kurum içi test planıdır. Canlı dağıtım yapılmadı. Gerçek fonlar için onay verilmedi.

## Geçiş sırası

1. Yeni yazma trafiğini durdurun ve tüm göndericileri kapatın. Başlamış gönderimler geri alınamaz. Açık işlem, onay, rezervasyon, karantina ve bekleyen yayın sayılarını kayıt altına alın. Yedek ve bağımsız arşiv makbuzlarını saklayın.
2. 0.5.0 sürümünde CREATED satırları komut özeti taşımıyor. Eski PENDING veya READY emirleri 0.6.0 arşiv denetimini karşılamaz. Eski işlemleri mutabakata alın. Gönderilmemiş işlemlerde ret veya süre dolumunu doğrulayın. Gerekirse yeni işlem ve yeni onaylar alın. UNKNOWN durumundaki kaydı yeniden göndermeyin. Durumu özgün kimlik ve sağlayıcı kanıtı ile kesinleştirin. Eski kayıtlara geriye dönük onay veya makbuz üretmeyin.
3. Ayrı şema sahibiyle PostgreSQL Flyway V4–V16 geçişlerini çalıştırın. Uygulama rolü şema veya tablo sahibi olmamalı. Rol, başka yönetici rollerinden yetki devralmamalı. Sadece yeni ve ayrılmış veritabanındaki yeni bir uygulama rolüne [örnek yetkiler](runtime-grants.sql) verin. Bu betik eski yetkileri kaldırmaz. Gerçek çalıştırma rolünde Flyway'i kapatın veya ayrı geçiş kimliği kullanın. Oturum açma sırlarını SQL dosyasına yazmayın.
4. Geri dönüş ihtiyacında trafiği ve gönderimi kapalı tutun. Yeni işlemler başladıysa eski yedeği doğrudan devreye almayın. Dış mali etkiler, arşivler, gelen mesajlar ve bekleyen yayınları önce uzlaştırın. Onaylı geri yüklemeyi ayrı veritabanında doğrulayın. Karma sürümlü göndericileri aynı anda açmayın.

## Üretim profili

- Kurum içi dağıtım ayarlarında SPRING_PROFILES_ACTIVE=prod açıkça verilmelidir. Varsayılan geliştirme profilini dağıtmayın. Özel bağlantı bileşenleri için gerçek TLS el sıkışması ve yetki testi ayrıca gerekir.
- Sunucuda TLS ve istemci sertifikası zorunlu olmalı. Spring için server.ssl.enabled=true ve server.ssl.client-auth=need kullanılır. İstemci güven deposu ile sunucu anahtarı sır yönetiminden gelmelidir. Veritabanı URL'si tek sslmode=verify-full ve isteğe bağlı sslrootcert parametresini kabul eder. Kimlik uçları HTTPS olmalıdır.
- CUSTODY_IDENTITY_REGISTRY=true yerel PostgreSQL yetki kaydını etkinleştirir. Alternatif kurumsal LiveAuthority ve DispatchAuthority adaptörleriyle aynı anda açmayın. Her firmada aktör, yetkili rol, gerçek kişiye ait opak person ve Unix saniyesi active_until ayrı kimlik yönetimi rolü tarafından sağlanır. token_revocation tablosuna firma ve jti eklenince ilgili giriş tokenı kabul edilmez. Aktörü tamamen durdurmak için üyeliği de sonlandırın. Önceki emirlerin gönderiminde üyelik ve rol yeniden kontrol edilir. JWT doğrulama ve POST imzası gereksinimleri devam eder.
- Prod açılışı SignatureVerifier olmadan engellenir. Gönderim için DispatchAuthority ve VaultPort gerekir. RabbitMQ sunucu sertifikası ve ana makine adı doğrulaması ile Kafka SSL veya SASL_SSL zorunludur. Her iki broker için hesap, yetki ve sertifika yenilemesi sahada sınanmalıdır.
- CUSTODY_AUDIT_DIRECTORY üretimde zorunlu, mutlak, yalnız bu veritabanına ayrılmış bir dizindir. Aynı veritabanının tüm kopyaları aynı arşivi kullanmalıdır. Uygulama yeni dosya oluşturup okuyabilmeli, eski dosyaları değiştirme veya silme hakkı olmamalıdır. Harici depoda saklama kilidi, şifreleme, bağımsız yönetim ve dizin senkronizasyon desteği doğrulanmalıdır. Yerel dosya sistemi tek başına WORM güvencesi vermez.
- Arşivleyici saniyede en çok 100 kaydı işler. Çökme sonrası var olan dosya yalnız birebir eşleşirse kabul edilir. Çakışmada içeriği silmeyin. İşlem kimlikleri ve denetim sırasıyla bağımsız inceleme başlatın. PostgreSQL tetikleyicisi normal kayıt değişikliklerini engeller. Ayrıcalıklı yöneticiye karşı bağımsız arşiv gerekir.
- Gönderimden önce CREATED kaydı (eski testlerde ayrıca yerel onay dosyaları) kimlik, komut özeti, aktör ve makbuzla karşılaştırılır. Hata yeni gönderimi bekletir. Daha önce iletilen işlemlerde durum sorgusu çalışmaya devam eder.

## Alarm ve kurtarma kabulü

[İzleme sorguları](monitor.sql) salt okunur izleme rolü içindir. Kuruma özel eşikler belirlenene kadar arşiv uyuşmazlığı, yetki dışı erişim, donma ve karantina olaylarını inceleyin. Bekleyen arşiv, UNKNOWN ve yayın kuyruğunun en eski yaşını izleyin. Operasyon sorumlusu alarm alıcısını, müdahale süresini, kurtarma süresini ve kabul edilen veri kaybını onaylamalıdır. Bildirim gönderimi yapılandırılmadı.

`./ops/verify-recovery.sh` ayrı boş test kümesi kurar. Sentetik işlemin sağlayıcı makbuzu veritabanının dışında tutulur. İlk JVM yanıt kaybı ile UNKNOWN bırakır. Public şemasındaki tüm tablolar, diziler ve denetim dosyaları [kurtarma kılavuzuna](recovery.md) göre karşılaştırılır. İkinci JVM geri yüklenmiş veritabanından aynı emri status ile tamamlar. Bu senaryo gerçek Vault, WORM kurumu, broker geri yüklemesi veya kurumun RTO/RPO hedeflerini doğrulamaz.

## Paket denetimi

```sh
java ops/VerifyPackage.java target/custody-proxy-0.15.0.jar ops/libraries.sha256
```

Önceki denetimdeki 60 kütüphaneyi yeni JAR ile karşılaştırır. Bilinmeyen bağımlılıkta işlemi durdurur. Temel listenin bütünlüğünü bağımsız ve yetkili sürüm deposunda koruyun. Listeyi yeni çıktıdan otomatik güncellemeyin. Yayın anahtarı, imzalı köken ve kurumsal bağımlılık değerlendirmesi ayrıca gerekir.
