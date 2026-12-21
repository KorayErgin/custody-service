# İmzalı HTTP yük provası

Bu test yalnız geçici kabul ortamında çalışır. Java 21, Maven çevrimdışı önbelleği ve yerel test imajları gerekir. Başka Docker provasıyla eşzamanlı çalıştırmayın.

```sh
CUSTODY_HTTP_ROUNDS=3 ./verify-local.sh
```

CUSTODY_HTTP_ROUNDS tanımlı değilse yalnız olağan kabul çalışır. Ölçüm 1–30 tur olabilir. CUSTODY_HTTP_WARMUP varsayılan 1, aralık 1–3. Isınma 0 ile biten tur numaralarıyla, ölçümler 1'den itibaren yazılır. Her tur target/signed-http-TUR.csv altında yalnız işlem adı, nanosaniye ve örneklenen JVM yığın baytlarını içerir. Sonraki koşudan önce önceki ölçümleri ayrı tutun.

SignedApiIT içindeki sözleşme kontrolleri bittikten sonra tek sentetik firma ve maker hesabı için altı eşzamanlı istemci aynı HTTP bağlantı havuzunu paylaşır. Her istemci yirmi kez yeni cüzdan talebi yapar, aynı anahtar ve gövdeyle tekrarlar ve kimliğiyle okur. Her turda 120 yeni kayıt, 120 tekrar ve 120 okuma beklenir. Her çağrı yeni JWT, her POST ayrıca RS256 JWS üretir. Yanıt durumu 200 olmalı. İlk cevap READY olmalı ve tekrar ile GET aynı JSON'u vermelidir. Her tur sonunda kimlik kümesi ve kalıcı tekrar kayıt sayısı doğrulanır. Kabul sırasında gönderim kapalıdır.

Ölçüm istemcide token oluşturmadan önce başlar ve HTTP yanıtı ayrıştırılınca biter. Hız, istek sayısının altı istemcinin birlikte başlatılması ile son işin bitişi arasındaki saniyeye bölümüdür. En yakın üst sıra yöntemiyle genel ve işlem bazında p95 ve p99 hesaplanır. Isınmada da doğruluk zorunludur. Ölçüm turlarında geçici yerel eşikler her grupta p95 en fazla 500 ms, p99 en fazla 1000 ms ve toplam hız en az 20 çağrı/sn olarak seçildi. Beklenmeyen hata ve mükerrer kayıt toleransı sıfır. PASS HTTP satırları yalnız tüm tur kontrolleri başarılıysa yazılır.

Bu ölçüm yerel HTTP, gerçek imza hesaplaması ve PostgreSQL erişimini içerir. TLS, gerçek kimlik sunucusu, Vault çağrısı ve tam transferin süresi ölçülmez. Heap değeri istek sonrasındaki en yüksek örnektir. Önceki testlerin açık Spring bağlamlarını da içerir. Ayrı bir heap bütçesi belirlenmedi. Kapalı çevrim yükte yavaşlama geliş hızını da düşürür. Tek başına p95 başarısı doygunluk sınırını göstermez. Önceki sürümde aynı imzalı HTTP deneyi bulunmadığından rezervasyon katmanı gecikmesiyle doğrudan kıyas yapılmamalıdır. Karşılaştırma için aynı deney dosyasıyla iki sürümü aynı donanım ve JDK'da eşit sayıda boş kurulumdan başlatın. Turlar arası fark delta ile karşılaştırılabilir büyüklükteyse hızlanma iddiasında bulunmayın.
