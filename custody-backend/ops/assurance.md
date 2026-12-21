# 0.11 kabul ve geçiş kılavuzu

## Gönderim açılmadan önce

1. Trafiği durdurun ve tüm eski gönderici kopyalarını kapatın. UNKNOWN durumları sağlayıcıdan sorgulayın. Yeni algoritma özeti nedeniyle eski profille onaylanmış emirler geçmez. İptal veya süre dolumu sonrasında yeni kimlik ve yeni onaylar gerekir. Hazırlıkta geri dönüş için [yedek ve kurtarma](recovery.md) provasını tamamlayın.
2. Ayrı şema sahibi ile Flyway V13–V16 geçişlerini uygulayın. V15 tüm geçmiş MATCH kayıtlarını geçici tabloda sırayla doğrular. Tarih zinciri, giriş, gider, ücret, kapanış ve belgelerin özetleri karşılaştırılır. Tutarsızlıkta geçiş durur. Hatalı günü bağımsız kaynaklarla inceleyin. Üretim verisini testi geçirmek için değiştirmeyin. Büyük geçmişte geçici disk ve bakım penceresini ölçün. Yarım geçişte trafiği kapalı tutun.
3. [Uygulama izinlerini](runtime-grants.sql) yenileyin. Üretim profili public şemasındaki PostgreSQL yazıcısına kısıtlı kimlikle bağlanır. spring.flyway.enabled=false ve custody.books.enabled=true tüm prod örneklerinde gereklidir. RuntimeBoundary başlangıçta ve gönderim öncesi belirli izinler, 12 tetikleyici ve yazıcı rolünü kontrol eder. Sonraki yetki değişiklikleri ve ayrıcalıklı kullanıcılar için bağımsız veritabanı izleme gerekir.
4. Kimlik sağlayıcı [RFC 8705 bölüm 3.1](https://www.rfc-editor.org/rfc/rfc8705.html#section-3.1) ile uyumlu cnf nesnesinin x5t#S256 alanına istemci sertifikası DER baytlarının SHA-256 özetini dolgusuz Base64URL olarak koyar. TLS doğrudan uygulamada sonlanmalıdır. Yönlendirilen sertifika başlığı kabul edilmez. Üretimde zorunludur. Test ortamında custody.security.certificate-binding=true ile açılır. cnf taşıyan token her durumda kontrol edilir.
5. Ayrı arşiv yöneticisi saklama gününü onaylar. custody.audit.retention-days için 1–36500 arası tam sayı seçilir. Prod için varsayılan verilmez. Uygulama [arşiv dizinine](README.md) yazdıktan sonra ayrı bir doğrulayıcı gerçek WORM nesnesinin kilit ve saklama bilgisini depodan okumalıdır. Bağımsız depo kurulumu ve doğrulayıcı kurum sorumluluğundadır. Yalnız veritabanındaki bir makbuzu kopyalamak yeterli güvence sağlamaz.
6. [İmzalı teyit ve rotasyon](retention.md) kurallarını uygulayın. Doğrulayıcı retention_proof ve retention_signature satırlarını birlikte yazar. Uygulama yalnız okur. Migration sonrası eski kanıtlar yeniden doğrulanmalıdır. Geçersiz imza gönderimi engeller. RETENTION_DELAY kayıtlarını SIEM üzerinden izleyin.
7. custody.dispatch.parallelism her kuyruk başına 1–16 arasında ayarlanır. Varsayılan 1. Gönderim ve durum sorgusu ayrı çalışır. Bir turda en çok 50 iş okunur. Aynı firma tek süreç ve tur içinde sırayla işlenir. Farklı firmalar paralel yürütülebilir. Bağlantı havuzu, API ve zamanlayıcı kapasitesini birlikte ölçün. Bağlayıcıda sonlu zaman aşımı ve tekil komut takibi gerekir. [Kapasite](capacity.md) ve [süreç kaybı](ha.md) testleri ortak PostgreSQL kaybını kapsamaz.

## Çevrimdışı Vault örnekleri

Kurumun anonimleştirdiği 39 olay için [yönlendirme listesi](../src/test/resources/event-actions.json) anahtarlarını dosya adı olarak kullanın. Örneğin AccountCreated.json tek bir ham zarf içermelidir. Tüm domainId değerleri 89b7a138-b12c-4db0-b099-d16529accc03 test UUID değerine eşlenmelidir. Benzersiz olay kimliği ve sıra korunur. Anahtar, token veya üretim verisi yüklemeyin. Dosyaları kaynak ağacının dışında tutun.

    ./ops/verify-samples.sh /absolute/anonymized/fixtures

Test, H2 üzerinde tekrar kabulü, yönlendirme ve çıktı baytlarını kontrol eder. Dışarıya veri göndermez. Yerel sözleşme 1.43.11 referansıdır. Kurulu sürüm, gerçek bağlantı, RPC yanıtı ve zincir özellikleri ayrıca doğrulanır.

## Geri dönüş

Hata halinde göndericileri kapatın. Yeni şemayla eski göndericileri başlatmayın. Önceki imzalı yedeği ayrı kümeye yükleyin. Yedekten sonraki dış etkileri, durumları, arşiv kanıtlarını ve aracı kuyrukları yeniden karşılaştırın. Açık belirsizlikte yalnız durum sorgusu çalıştırın. Eşleşmeyen bakiye, kayıp kabul edilmiş komut, yetkisiz işlem, eksik kanıt ya da birden fazla gönderim geçişi durdurur.
