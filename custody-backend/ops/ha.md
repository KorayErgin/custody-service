# İki gönderici JVM ile kesinti provası

Kapsam, aynı yazılabilir PostgreSQL kümesini kullanan iki Dispatcher örneğinin tek transfer için yarışmasıdır. Yalnız sentetik kullanıcı ve VaultPort kullanılır. Ayrı JVM'ler farklı işletim sistemi süreçleridir. Aynı makinede ve ortak disk üzerinde çalışırlar.

## Çalıştırma

Backend kökünde JDK 21, çevrimdışı Maven önbelleği, Docker Compose ve yerel postgres:16-alpine imajı gerekir. Diğer provaları kapatın. TCP 35432 yalnız loopback üzerinde açılır. Bu provaları canlı ortam değişkenlerinin bulunmadığı bir test hesabında çalıştırın.

```sh
./ops/verify-ha.sh
```

Komut yeni bir Compose projesi açar. Hazırlık JVM'i şemayı kurar ve [uygulama izinlerini](runtime-grants.sql) geçici ha_runtime hesabına tanımlar. İki göndericiye yönetici parolası iletilmez. Parolaları, erişim bilgilerini ve uygulama günlüklerini rapora taşımayın. Betik çıkarken geçici dosyaları ve yalnız bu test kümesini kaldırır.

## Kabul ve durdurma ölçütleri

1. [HaDrill](../src/test/java/studio/custody/core/HaDrill.java) 100 atomik birimlik cüzdan ve iki onaylı 60 birimlik Bitcoin transferi hazırlar. Ücret 1 birimdir.
2. İki JVM de aynı READY kaydını okumadan başlama bariyeri açılmaz. Her ikisi de Dispatcher.process çalıştırır. Her dış gönderim denemesi kalıcı bir dosyaya eklenir.
3. Kazananın sentetik makbuzu diske yazılır. Çocuk JVM yanıt dönmeden 42 koduyla durur. Diğer işçi eski READY anlık görüntüsünü reddetmelidir. Ana süreç UNKNOWN ve bir gönderim görmeden devam etmez.
4. Sağ kalan JVM yeniden sorgulama zamanından önce sağlayıcıya erişmemelidir. Denetimli saat 61 saniye ilerletilir ve mutabakat iki kez çalıştırılır. Tek durum sorgusu, tek DISPATCH, tek SETTLED ve 39 birim bakiye gerekir. Herhangi bir tekrar, süre aşımı, beklenmeyen çıkış veya eksik PASS durumunda kabulü durdurun.

## İşletim sınırları

Sanal saat, gerçek devralma süresi ölçümü sağlamaz. Tek yazıcı PostgreSQL kaybedildiğinde iki gönderici de durabilir. Çok bölgeli ağ kesintisi, veritabanı lider seçimi, mesaj kümesi, gerçek sağlayıcı, bağımsız WORM saklama ve tam HTTP servis kümesi bu provanın kapsamı dışındadır. Üretim RTO ve RPO değerleri işletim ekibince onaylanmalıdır.

Canlı kesintide gönderimleri durdurun. UNKNOWN_TIMEOUT ve HELD alarmlarını, dış sağlayıcı makbuzlarını ve denetim kayıtlarını eşleştirin. Belirsiz komutları yeniden göndermeyin. Veritabanı kaybında [geri yükleme kılavuzunu](recovery.md) uygulayın. Durum tutarlılığı, arşiv ve rezervasyonlar doğrulandıktan sonra yetkili operasyon sorumlusu tekrar hizmete açmayı değerlendirmelidir.

## İmzalı arşiv provası

İki alt süreç de 365 günlük sentetik saklama politikasıyla başlar. Geçici dizinde denetim dosyaları vardır. İmza kanıtı henüz yokken her işçi RETENTION_UNVERIFIED alır. Hazırlık süreci hiçbir çağrı yapılmadığını ve emrin READY kaldığını kontrol eder. Ayrı yetkileri olan ha_attestor bağlantısı dosyaların özetlerini karşılaştırır. Geçici Ed25519 anahtarıyla oluşturma ve iki onayın saklama beyanını imzalar. Gönderici süreçlere yalnız açık anahtar verilir. Saklama süresi simüle edilir. Gerçek nesne kilidi veya ayrı fiziksel arşiv sınanmaz.
