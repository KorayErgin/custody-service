# Davranış kontrolleri · 0.8

Bu başlangıç eşikleri ürün varsayımıdır. Kurumun risk onayı ve gerçek geçmişle kalibrasyon bekleniyor. Kurallar [BehaviorRisk.java](../src/main/java/studio/custody/BehaviorRisk.java) içinde sabit. Eşik değişikliği yeni derleme ve regresyon gerektirir.

Her sorgu firma ve ağ ile sınırlandırılır. Hesaplama talep ve gönderim sırasında firma kilidi altında yapılır. Pencere başlangıcı hariç, bitişi dahildir. Aday toplamı tutar ve ücretin atomik birimlerdeki toplamıdır. Gönderimde mevcut işlem kendisiyle karşılaştırılmaz.

| Kod | Başlangıç kuralı |
|---|---|
| ANOMALY_ACTOR_RATE | Son beş dakikada aynı başlatıcı için altıncı transferi engeller. Girişte kayda alınan talepleri, gönderimde gönderim zamanı olan denemeleri sayar. |
| ANOMALY_SPLIT | Son on dakikada aynı cüzdanda aday dahil en az üç transferin toplamı ağın tek işlem sınırını aşarsa engeller. Süresi dolmuş ve reddedilmiş kayıtlar hariçtir. Girişte oluşturma, gönderimde gönderim zamanı esas alınır. |
| ANOMALY_AMOUNT | Aynı cüzdanda son otuz günde gönderilmiş, kesinleşmiş son 51 transferin medyanını kullanır. En az dokuz örnek varsa medyanın beş katını aşan bir adayı engeller. |

Başlangıç döneminde medyan kuralı yeterli örnek bekler. Diğer kontroller yürürlükte kalır. Reddedilen yeni talep için HTTP 409 beklenir. Gönderimde kural tetiklenirse dış çağrı yapılmamalı, rezervasyon kendiliğinden kalkmamalıdır. Normal süre sonu ve ret kuralları ayrı değerlendirilir.

Kural motoru yeni müşteri verisi saklamaz. Mevcut işlem kayıtlarını okur. Yalnız karar kodları loglanmalıdır. Meşru toplu işlemler de eşikleri aşabilir. Risk sahibi geçmiş anonim örneklerle hatalı ret oranını ve personel bazlı ilave kontrol gereksinimini değerlendirmelidir. [Sınır testleri](../src/test/java/studio/custody/BehaviorRiskTest.java) H2 ve sabit saat kullanır. Gerçek PostgreSQL yükü altında gecikme bilinmiyor.
