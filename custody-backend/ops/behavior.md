# Davranış kontrolleri · risk-v2

Bu başlangıç eşikleri ürün varsayımıdır. Kurumun risk onayı ve gerçek geçmişle kalibrasyon bekleniyor. Günlük mutabakat etkinse profil eksikliği transferi engeller. Mutabakat kapalıyken profil bulunmadığında [BehaviorRisk.java](../src/main/java/studio/custody/core/BehaviorRisk.java) 0.8 eşiklerini korur. Profil etkinleşince aşağıdaki ek kurallar devreye girer.

Her sorgu firma ve ağ ile sınırlandırılır. Hesaplama talep ve gönderim sırasında firma kilidi altında yapılır. Pencere başlangıcı hariç, bitişi dahildir. Aday toplamı tutar ve ücretin atomik birimlerdeki toplamıdır. Gönderimde mevcut işlem kendisiyle karşılaştırılmaz.

| Kod | Başlangıç kuralı |
|---|---|
| ANOMALY_ACTOR_RATE | Son beş dakikada aynı başlatıcı için altıncı transferi engeller. Girişte kayda alınan talepleri, gönderimde gönderim zamanı olan denemeleri sayar. |
| ANOMALY_SPLIT | Son on dakikada aynı cüzdanda aday dahil en az üç transferin toplamı ağın tek işlem sınırını aşarsa engeller. Süresi dolmuş ve reddedilmiş kayıtlar hariçtir. Girişte oluşturma, gönderimde gönderim zamanı esas alınır. |
| ANOMALY_AMOUNT | Aynı cüzdanda son otuz günde gönderilmiş, kesinleşmiş son 51 transferin medyanını kullanır. En az dokuz örnek varsa medyanın beş katını aşan bir adayı engeller. |

Başlangıç döneminde medyan kuralı yeterli örnek bekler. Diğer kontroller yürürlükte kalır. Reddedilen yeni talep için HTTP 409 beklenir. Gönderimde kural tetiklenirse dış çağrı yapılmamalı, rezervasyon kendiliğinden kalkmamalıdır. Normal süre sonu ve ret kuralları ayrı değerlendirilir.

İşlem gövdesine profil parmak izi eklenir. Kural motoru yeni müşteri verisi saklamaz. Mevcut işlem kayıtlarını okur. Yalnız karar kodları loglanmalıdır. Meşru toplu işlemler de eşikleri aşabilir. Risk sahibi geçmiş anonim örneklerle hatalı ret oranını ve personel bazlı ilave kontrol gereksinimini değerlendirmelidir. [Sınır testleri](../src/test/java/studio/custody/core/BehaviorRiskTest.java) H2 ve sabit saat kullanır. Gerçek PostgreSQL yükü altında gecikme bilinmiyor.

## Firma ve ağ profilleri

risk_profile tablosunda her firma ve ağ için en fazla bir profil bulunur. Erişim uygulama için yalnız SELECT olmalıdır. Ayrı yetkili politika yöneticisi her değişiklikte aynı tenant satırını FOR UPDATE ile kilitler ve revision değerini artırır. Tüm alanlar zorunludur.

| Alan | Geçerli aralık | Etki |
|---|---|---|
| revision | 1 ve üzeri | Profil sürümü |
| actor_max | 1–1000 | Beş dakikada izin verilen başlatıcı emir sayısı |
| split_count | 2–100 | Parçalı transfer kontrolünün devreye girdiği adet |
| median_multiple | 2–100 | Medyan tutar için üst çarpan |
| mad_multiple | 1–100 | Medyan mutlak sapma için üst çarpan |
| min_samples | 5–51 | Medyan ve sapma için asgari geçmiş |
| protect_destination | true veya false | Önceki kesinleşmiş hedef ve revizyonuna kilitleme |

Yeni transferin onaylanan gövdesindeki riskProfile alanı risk-v2 algoritma sürümü ve tüm profil değerlerinin SHA-256 özetidir. Önceki risk-v1 özeti taşıyan bekleyen transferler yeni algoritmayla gönderilemez. Geçişte eski emirleri sonuçlandırın veya yeni emir ve onay alın. Profil yoksa default-v1 kullanılır. Gönderim öncesi profil yeniden okunur. Profil ekleme, silme veya değiştirme bekleyen emri ANOMALY_PROFILE_CHANGED ile tutar. Eski profili geri yükleyerek gönderime zorlamayın. Süresi dolan emri yeni onaylarla yeniden değerlendirin. Geçersiz yapılandırma ANOMALY_CONFIG ile reddedilir. Geçmişte profil alanı olmayan emirler yalnız varsayılan profille uyumludur.

## İstatistiksel sapma ve hedef

Aynı firma, ağ ve cüzdanda son 30 günlük kesinleşmiş 51 örneğe kadar ücret dahil tutar medyanı M, mutlak sapmalarının medyanı MAD kabul edilir. Aday toplam, M + mad_multiple × max(MAD, 1 atomik birim) sınırını aşarsa ANOMALY_DEVIATION döner. Karşılaştırma tamsayılarla yapılır. Eşit değer geçer. Sabit geçmişte artışlar düşük eşikte durabilir. Örnek sayısı yetersizse istatistiksel kurallar bekler. Frekans, parçalama ve temel tutar limitleri çalışmaya devam eder.

Hedef koruması açıkken aynı firma, ağ ve cüzdanın gönderim zamanına göre son kesinleşmiş transferinin komut özeti ve kayıt alanları doğrulanır. Önceki adres veya teklif revizyonu farklıysa ANOMALY_DESTINATION, geçmiş yoksa ANOMALY_NO_DESTINATION_HISTORY döner. Son kayıt eşit zamanda işlem kimliğiyle seçilir. Yeni cüzdanda özellik etkinleştirilmeden önce onaylanmış ilk transfer gerekir. Sağlayıcı her ücret teklifinde revizyon artırıyorsa bu seçenek meşru emirleri de engeller. Revizyon anlamı kurum tarafından doğrulanmadan açılmamalıdır.

Kural sonuçları ayrı kesinti kodları taşır. Bu katman hareket geçmişi üzerinden çalışan savunma kontrolüdür. Harici adres istihbaratı, yaptırım taraması veya kara para aklamayı önleme yeterliliği sağlamaz. Geçmiş verinin saklama ve silme süresi kurum veri sahibine aittir. Örnekler silinirse istatistiksel eşik için yeterli geçmiş kalmayabilir.

## Profil etkin olduğunda ek kontroller

**ANOMALY_DRIFT** kademeli artışları tek yönlü CUSUM ile inceler. Son dört kesinleşmiş işlem ve aday hariç tutularak 30 günlük pencereden en fazla 51 kesinleşmiş transfer seçilir. En az min_samples referans işlem ve ayrıca dört kesinleşmiş gözlem gerekir. Referans medyanı M, ölçek S ise referans MAD ile bir atomik birimin büyüğüdür. Tutarlar ücret tavanını içerir.

Sıfırdan başlayarak son dört gözlem eskiden yeniye, ardından aday işlenir. Her adımda puana min(tutar − M − S, 2 × S) eklenir. Negatif puan sıfırlanır. Adayın katkısı pozitifse ve puan 5 × S sınırını aşarsa transfer durur. Tek bir aykırı işlem tek başına bu sınırı aşamaz. Medyan ve MAD eşikleri ayrıca çalışır. Aynı saniyedeki gözlemler işlem kimliğine göre sıralanır.

**ANOMALY_SMALL_SERIES** son saatteki küçük çıkışları başlatıcıdan bağımsız olarak aynı firma, ağ ve cüzdanda sayar. Karşılaştırma medyanı son saat hariç 30 günlük penceredeki en son 51 kesinleşmiş transferden hesaplanır. Bu ayrı grupta min_samples kadar işlem yoksa kontrol bekler. Medyanın yarısı veya daha azı küçük kabul edilir. Aday da küçükse ve aday dahil küçük çıkış sayısı max(4, split_count) değerine ulaşırsa transfer durur. Girişte oluşturma, gönderimde gönderim zamanı kullanılır. Reddedilen ve süresi geçen kayıtlar hariçtir. Geçmiş kayıtlar aynı aktöre bağlı olmak zorunda değildir.

Bu kurallar yeni kişisel veri, puan geçmişi veya harici bağımlılık eklemez. Firma ve ağ profili bulunduğunda doğrudan devreye girer. Öngörülen eşikler kurum onayı bekler. Düzenli toplu ödemeler ve olağan hacim artışı hatalı durdurulabilir. Risk sahibi anonim kurum geçmişiyle kontrol başına yanlış ret oranını ölçmeli, ölçümleri kabul etmeden canlı gönderimi açmamalıdır.
