# Belirsiz emirler ve rezervasyon yönetimi

## Durumlar

| Durum | Risk görevlisinin yapacağı işlem | Bakiye |
|---|---|---|
| PENDING veya READY | Gönderilmemiş emir 900 saniyeyi doldurunca süre sonu işçisini izleyin. | EXPIRED kaydıyla rezervasyon kalkar. |
| UNKNOWN | Sağlayıcı kimliği ve komut özetiyle durum sorgusu isteyin. Yeni transfer oluşturmayın. | Zaman aşımı ve alarm onayı blokajı kaldırmaz. |
| SETTLED | Sağlayıcı sonucu ile bakiye sürümünü karşılaştırın. | Eski bakiye sürümü kabul edilmez. |
| REJECTED | Başlatma sonrası yerel ret veya dış kesin ret kanıtını inceleyin. | Kesin dış ret için yalnız ilgili rezervasyon kalkar. |

Süre sonu görevi açılıştan 30 saniye sonra başlar. Beş saniye arayla en fazla 200 uygun kayıt seçer. Yalnız gönderim zamanı boş, süresi geçmiş PENDING veya READY kayıtlarını firma kilidi altında değiştirir. Tekrar bekleme süresi ve iş yoğunluğu gecikme yaratabilir. Sağlayıcı çağrısı yapmaz. Gönderim kapalıyken de çalışır.

## Operatör akışı

1. GET /v1/alerts üzerinden açık alarmı inceleyin. POST /v1/alerts/{id}/ack ile alındı verilebilir. Bu eylem emir durumunu değiştirmez.
2. GET /v1/reconciliations en fazla 100 UNKNOWN kaydını kimlik sırasıyla döndürür. Sonraki sayfayı son kimlikle ?afterId=... üzerinden okuyun. Liste canlıdır. Sonradan eklenen küçük kimlikleri görmek için baştan tarayın.
3. İlgili kaydın güncel digest değerini doğrulayın. Risk rolüyle POST /v1/reconciliations/{id} çağrısına yalnız `{"digest":"<işlem özeti>"}` gönderin. Her yazma çağrısında JWT, POST imzası ve tekrar anahtarı gereklidir. Kimlik ve özet eşleşmezse durum değiştirilmez. Farklı anahtarla yeni talepte 30 saniye bekleme uygulanır. Firma donmuşken bu sorgu yapılabilir.
4. queued=true yalnızca sorgunun öne alındığını gösterir. Sonucu cüzdan veya transfer GET ucundan takip edin. Aynı anahtarla tekrar ilk yanıtı döndürür. Talep gönderen kişi mali sonuç giremez.
5. CUSTODY_DISPATCH_ENABLED=true yeni emirleri gönderir ve durumu da sorgular. Yeni gönderimleri kapatıp yalnız durum sorgusu açmak için CUSTODY_DISPATCH_ENABLED=false ve CUSTODY_RECONCILE_ENABLED=true kullanın. İkisi de kapalıysa manuel talep 503 döner. Firma dondurma, başlamış sağlayıcı çağrısını geri almaz.
6. Kanıt bulunamazsa risk ve entegrasyon sorumlularına aktarın. Partner kayıtları, zincir durumu ve işlem komutu uzlaşana kadar rezervasyonu koruyun. Veri tabanından doğrudan durum güncellemeyin. Otomatik serbest bırakma veya tekrar gönderme yapmayın.

## Sağlayıcı adaptörü

VaultPort.Result yerel proxy sözleşmesidir. Bu sınıf Ripple'ın gerçek yanıt şemasını tanımlamaz. Eski üç parametreli kurucu korunmuştur. Bağlayıcıyı yeni sürümle yeniden derleyin.

Yalnız kimliği doğrulanmış status çağrısı üzerinden, bir transferin artık hiçbir koşulda işlenemeyeceği ve ücret dahil hiçbir fonun hareket etmediği sağlayıcı tarafından nihai olarak kanıtlanmışsa REJECTED ve FinalRejection döndürün. Kanıtı doğrulama ve bağımsız saklama bağlayıcının görevidir. Komut özeti, saklanan özgün kanıtın benzersiz SHA-256 özeti ve güvenilir bakiye sürümü gerekir. Kanıt özeti imza yerine geçmez. Bakiye sürümü gönderim başlangıcından eski olamaz. Daha yeni sürüm gerekiyorsa eski gözlemler reddedilir.

HTTP hatası, 404, bekleme süresinin dolması, RabbitMQ mesajı veya çıplak REJECTED yeterli değildir. Redde rağmen ücret yansımışsa bu akışı kullanmayın. Çelişki halinde UNKNOWN korunur ve yetkili inceleme gerekir. Kanıt tablosu V10 ile normal değişikliklere karşı korunur. Denetim ve veri tabanı yöneticisi yetkileri ayrı tutulmalıdır.
