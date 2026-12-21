# Bağımsız saklama teyidi · V16

## Güven sınırı

Proxy bir saklama beyanını kontrol eder. Depodaki kilidin gerçekliğini bağımsız arşiv işletmeni doğrular. Bu hizmetin imza anahtarı proxy'ye veya uygulama veritabanına verilmez. Bağımsız doğrulayıcı, nesnenin saklama modunu ve bitiş tarihini doğrudan depodan okumalı, nesneyi indirerek makbuzun SHA-256 özetiyle karşılaştırmalı ve yalnız birbiriyle uyumlu bulguları imzalamalıdır. Anahtarları platformun POST ve TLS anahtarlarından ayırın.

## Kurulum ve geçiş

1. Yeni gönderimleri durdurun. Bekleyen komutları envantere alın. Önceden gönderilenleri yalnız durum sorgusuyla takip edin.
2. Şema sahibi V16'yı uygular. [Uygulama rolü](runtime-grants.sql) iki makbuz tablosunda yalnız SELECT kullanır. Arşiv doğrulayıcısına ayrı kimlikle audit_receipt için SELECT, retention_proof ve retention_signature için SELECT ve INSERT gerekir. Tablo sahipliği, UPDATE, DELETE, TRUNCATE veya şema oluşturma yetkisi vermeyin. Yetkileri gerçek kimliklerle tekrar kontrol edin.
3. Her depoya kalıcı ve farklı custody.audit.archive-id atayın. Değer 1–64 ASCII harf, sayı, nokta, alt çizgi veya tire olabilir. custody.audit.verifier-keys ayarına virgülle ayrılmış bir ila dört Ed25519 açık anahtarı girin. Her biri X.509 SubjectPublicKeyInfo DER baytlarının standart Base64 kodlamasıdır. Gizli anahtar veya PEM başlığı girilmez. Ayarları yalnız güvenilen dağıtım kanalından sağlayın.
4. custody.audit.retention-days pozitifse bu ayarlar zorunludur. Üretimde sıfır kabul edilmez. V16 önceki makbuzları otomatik imzalamaz. Saklama süresi devam eden kayıtları depoda yeniden doğrulayın. Önceki değişmez makbuza karşılık gelen imzayı yalnız kontrol başarılıysa ekleyin. Kanıt sağlanamıyorsa gönderimi kapalı tutun.
5. Yeni kayıt için iki satırı tek veritabanı işleminde ekleyin. retention_proof alanları seq, digest, object_id, verified_at ve retained_until sırasındadır. retention_signature alanları seq, key_id ve signature sırasındadır. key_id açık anahtarın SPKI DER baytlarının SHA-256 özetidir. Küçük harfli 64 haneli hexadecimal biçim kullanın. signature 64 baytlık Ed25519 imzasının dolgusuz Base64URL kodudur. 86 karakter gerekir.
6. Anahtar yenilemede önce yeni açık anahtarı eskisiyle birlikte tüm kopyalarda etkinleştirin. Kayıtları yeni anahtarla yeniden doğrulayıp aynı seq ve yeni key_id ile ekleyin. Geçerli imzası olmayan kayıt kalmadığını kontrol ettikten sonra eski anahtarı çıkarın. Anahtar ifşasında yeni gönderimi durdurup etkilenen güveni kaldırın. Daha önceki delilleri silmeyin.

## İmzalanan baytlar

Aşağıdaki yedi alan UTF-8 olarak tek LF ile ayrılır. Sonunda LF yoktur. Sayılar ondalık, işaretsiz ve baştaki sıfırlar olmadan yazılır. Zamanlar Unix saniyesidir. Özet, denetim dosyasının küçük harfli SHA-256 değeridir. Nesne kimliği saklama süresince tekil olan opak depo referansıdır.

```text
custody-retention-v1
<archive-id>
<seq>
<digest>
<nesne kimliğinin UTF-8 baytları, dolgusuz Base64URL>
<verified_at>
<retained_until>
```

[Doğrulayıcı](../src/main/java/studio/custody/core/RetentionVerifier.java) makbuzu arşiv kimliğine bağlar. [Test](../src/test/java/studio/custody/core/RetentionVerifierTest.java) aynı ileti biçimini doğrulayıcıdan bağımsız üretir.

## İzleme ve hata

Gönderim öncesinde CREATED ve transferlerde iki approve satırının her biri tekrar doğrulanır. Eksik, imzasız, süresi yetersiz veya yanlış anahtarlı kayıt RETENTION_UNVERIFIED ile gönderimi durdurur. Bu durumdaki READY emrini körlemesine tekrar oluşturmayın. Yetkili durumu sorgulayın.

Gecikme eşiğini aşan makbuzlar varsayılan olarak her saniye en çok 256 satırlık sayfalarla kontrol edilir. RETENTION_DELAY uyarısı kaynak sıra numarası başına bir defa kaydedilir. Alındı verilmesi geçersiz makbuzu geçerli kılmaz. Tarama yüksek su işaretine ulaştığında baştan başlar. Gecikme eşiği tam tarama süresini içermez. Büyük arşivlerde tam tur süresini ve tarama hızını ölçün. Eksik makbuzlar ayrıca ARCHIVE_DELAY üretir. Gerçek saklama hizmeti kesintisi ve anahtar devri kurum ortamında sınanmalıdır.
