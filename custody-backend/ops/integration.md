# Java proxy 0.15.0 entegrasyon sözleşmesi

Önce [platform ve cüzdan türü geçişini](platforms.md) inceleyin. 0.11 ve sonrası için [zorunlu üretim kontrolleri ve geçiş](assurance.md) geçerlidir.

## Trading platformu

[OpenAPI](../openapi.json) proxy için 33 yol tanımlar. Ripple'ın API sözleşmesi ayrıdır. Her çağrı için Bearer JWT, her POST için ayrıca X-Signature ve Idempotency-Key zorunludur.

Önerilen JWS profili kuruma özgü bir seçenek olarak kodlandı. Varsayılan kapalıdır. Kurum bu profili kabul ederse aşağıdaki ayarları harici Spring yapılandırmasına ekleyin. Kullanılan adlar ve yollar örnektir. Farklı bir imza formatı kullanılacaksa JWS seçeneğini kapalı bırakıp tek bir SignatureVerifier sağlayın.

```yaml
custody:
  identity:
    registry: true
  signature:
    jws:
      enabled: true
      audience: custody-api
      keys:
        - kid: maker-01
          firm: demo
          actor: operator-01
          pem: /etc/custody/public/maker-01.pem
```

Her imzacı için ayrı RSA açık anahtarı gerekir. Dosya SPKI biçiminde BEGIN PUBLIC KEY ile başlayan PEM olmalıdır. En az 2048 bit RSA anahtarı kullanılır. kid benzersiz olmalıdır. Aynı anahtar birden fazla kimliğe bağlanamaz. Anahtarlar başlangıçta yüklenir. Anahtar değişiminde listeyi yenileyip tüm kopyaları yeniden başlatın. Acil durumda kişinin aktif yetkisini de kaldırın. Özel imza anahtarları proxy'ye verilmez.

X-Signature değeri compact JWS biçimindedir. Korunan başlıkta yalnız alg=RS256, typ=custody-request+jws ve kid bulunur. İmzalı JSON yükü tam olarak aşağıdaki alanları içerir.

| Alan | Değer |
|---|---|
| aud | Yapılandırılmış JWS hedefi |
| firm, actor | Anahtara bağlı firma ve aktör. JWT firm ve sub ile aynı olmalı. |
| iat, exp | UTC Unix saniyesi, tamsayı. Gelecek başlangıç kabul edilmez. Geçerlilik en çok 60 saniye. |
| method | POST |
| rawPath | HTTP sunucusunun gördüğü özgün istek yolu |
| query | Soru işareti olmadan özgün sorgu, yoksa boş metin |
| contentType | Content-Type başlığının tam değeri |
| idempotencyKey | Idempotency-Key başlığının tam değeri |
| bodySha256 | İletilen ham gövdenin küçük harfli SHA-256 hex özeti |

JSON gövdesini imzadan sonra yeniden biçimlendirmeyin. İstek yolunu veya sorguyu değiştiren ters vekil kuralları imza eşleşmesini etkiler. Süresi geçmiş bir çağrıyı tekrar ederken yeni imza ve aynı işlem anahtarını kullanın. Kimlik doğrulama için üretilen JWT ile işlem imzası ayrı mekanizmalardır. MFA karar tokenı için [ana kılavuz](../README.md) geçerlidir.

[SignedApiIT](../src/test/java/studio/custody/core/SignedApiIT.java) geçici anahtarlarla gerçek istemci isteğinin nasıl oluşturulduğunu gösterir. Testte yerel HTTP vardır. Üretim mTLS koşulları devam eder.

## Vault ve olaylar

1. Yetkili yönetici, izin verilen domain UUID'sini vault_domain tablosunda doğru firmaya bağlar. Kayıtlar dış olaylardan türetilmez. Bu sürümde bir domain bir firmaya aittir. Aynı firmanın birden çok domain'i olabilir. Her güven alanı için ayrı kuyruk ve topic erişim politikası uygulanır.
2. Kurumun VaultPort bağlayıcısı doğrulanmış sağlayıcı yanıtında bir referans elde ettiğinde Spring tarafından sağlanan VaultReferences.bind(command, domain, kind, entity) çağrısını yapar. Yanıt, komut ve domain ilişkisi ayrıca bağlayıcıda doğrulanmalıdır. ACCOUNT cüzdana, TRANSFER ve TRANSACTION transfere, INTENT ilgili işleme karşılık gelir. Bir zincir işlemi birden çok transfer içerebilir. Bağlayıcı bu çağrıyı dış servis isteği sırasında açık veritabanı işlemi tutmadan yapmalıdır.
3. RabbitMQ üzerinden gelen geçerli mesajın kimliği, domain'i ve türü kontrol edilir. İlgili iş kaydı, son durum, denetim ve Kafka outbox kaydı aynı PostgreSQL işleminde yazılır. Güven ve karantina gibi inceleme olayları yalnız eşlenen firmaya kaydedilir. Bakiye bildirimleri nakit değerini değiştirmez. Bakiye uç noktası VaultPort üzerinden güncel gözlem ister.
4. Referansı eşleşen UNKNOWN emrin bir sonraki durum sorgusu öne alınır. Olay önce gelirse eşleme sırasında kayıtlı son olay kontrol edilir. Eşleme yokken normal durum sorgusu devam eder. İzinli domain için geçerli olayın Kafka aktarımı eşleme beklemez. Mesaj hiçbir zaman tek başına ACTIVE veya SETTLED kararı vermez.
5. Dağıtıcı etkinse status çağrısı sağlayıcı kanıtını kontrol eder. Belirsiz sonuçta rezervasyon korunur. Tekrar submit yapılmaz. Gönderim ve broker köprüsü ayrı ayrı açılır. Dış Vault ve HSM adaptörleri bu pakette bulunmaz.

[İşletim](README.md) · [rol izinleri](runtime-grants.sql) · [örnek Vault veri eşlemeleri](../src/main/java/studio/custody/vault/Vault143.java)
