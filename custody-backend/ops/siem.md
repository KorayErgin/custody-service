# SIEM alarm teslimi

Gönderim varsayılan olarak kapalıdır. Devreye almadan önce dış gönderim onayı alın. Tek alıcı tüm firmaların geçmiş, kayda alınmış ve operatörce onaylanmış alarmlarını da alır. Firma, referans, ham olay ve hata metni aktarılmaz. Alıcı değişikliği önceki teyitleri sıfırlamaz.

Spring ayarları

- `custody.siem.enabled=true`
- `custody.siem.endpoint=https://siem.example.invalid/alerts` yerine sabit kurum içi adres. Kullanıcı bilgisi, sorgu, fragment ve yönlendirme yasaktır. Ağ çıkışını bu hedefe sınırlayın.
- `custody.siem.key-store` tek istemci anahtarı ve sertifika zincirini barındıran PKCS12 dosyasının mutlak yoludur. `custody.siem.trust-store` yalnız SIEM için güvenilen sertifikaları içeren ayrı PKCS12 dosyasıdır.
- `custody.siem.key-store-password` ve `custody.siem.trust-store-password` değerlerini gizli bilgi yöneticisinden sağlayın. Dosyaları salt okunur bağlayın. Sertifika yenilemesinde kademeli yeniden başlatın.
- `custody.siem.poll-ms` varsayılanı 1000 ms. Her tur en çok 25 alarm işler.

Alıcı TLS 1.2 veya 1.3 üzerinden istemci sertifikasını zorunlu tutmalı ve yetkilendirmelidir. İstemci sertifikasının oturumda kullanıldığının uygulama kontrolü yanıt aşamasındadır. İlk denemeden önce alıcının sertifikasız bağlantıyı reddettiğini doğrulayın.

POST JSON örneği

```json
{"id":"ffffffffffffffffffffffffffffffff","code":"FROZEN","created":1735689600}
```

`created` Unix saniyesidir. `Idempotency-Key` alarm kimliğidir. Alıcı aynı kimlikle gelen tekrarı kalıcı olarak tekilleştirmeli ve kaydı kesinleştirdikten sonra HTTP 200 veya 204 ile tek bir `X-Alert-Id` başlığında aynı kimliği döndürmelidir. Teyit kaybında tekrar mümkündür. Bağlantı 3 saniye, istek 5 saniye, yanıt bekleme 6 saniye ile sınırlıdır. Başarısız denemeler 5 saniyeden başlayarak iki kat artan ve 900 saniyede sınırlanan aralıklarla sürer. İşçi kaybında 30 saniyelik rezervasyon dolunca işlem yeniden alınır. Kopyaların saatlerini eşitleyin.

Bekleyen kayıtları bağımsız izleyin. Eşik ve müdahale süresi kurum tarafından belirlenmelidir.

```sql
select count(*) as pending, min(a.created) as oldest, max(d.attempts) as attempts
from ops_alert a left join siem_delivery d on d.alert_id=a.id
where d.delivered_at is null;
```

Kesintide hedef erişimini, sertifika süresini ve teyit başlığını denetleyin. Teslim tablosunu alarm kayıtlarıyla birlikte yedekleyin. Geri yükleme sonrasında tekrarları aynı kimlikle teyit edin. Teslim teyidi operatör onayı yerine geçmez.

## İzole mTLS kabulü

[SiemTlsIT](../src/test/java/studio/custody/core/SiemTlsIT.java) Java 21 ile yalnız 127.0.0.1 üzerinde geçici HTTPS alıcısı ve tek kullanımlık PKCS12 depoları kurar. H2 işlem kayıtlarını saklar. Her deneme yeni teslim işçisi kullanır. Test saatinin ilerlemesi gerçek gecikmeyi ölçmez.

```sh
mvn -B -o -Dtest=SiemTlsIT test
```

| Sanal saniye | Durum | Beklenen sonuç |
|---|---|---|
| 100 | Sunucuya güvenilmiyor | Alıcıya HTTP ulaşmaz, TRANSPORT |
| 105 | İstemci sertifikası alıcı tarafından tanınmıyor | Alıcıya HTTP ulaşmaz, TRANSPORT |
| 115 | Doğru mTLS, 204 ve farklı alarm kimliği | NO_ACK, teslim açık |
| 134 | Geri çekilme süresi devam ediyor | Yeni HTTP isteği yok |
| 135 | Aynı alarm doğru kimlikle onaylanıyor | Tek kesinleşme, operatör onayı boş |
| 999 | Teslim edilmiş kayıt taranıyor | Yeni HTTP isteği yok |

Test iki HTTP isteğinde aynı gövde ve Idempotency-Key bekler. Yalnız id, code ve created aktarılabilir. Firma, kaynak ve referans için sentetik işaretlerin başlıklara taşınmadığı da kontrol edilir. Alıcı tarafındaki kalıcı tekilleştirme, gerçek sertifika yenilemesi ve nöbetçi eskalasyonu kurum ortamında ayrıca doğrulanmalıdır.
