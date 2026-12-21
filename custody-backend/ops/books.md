# Cüzdan bazında gün sonu mutabakatı

Tüm tarihler UTC, tutarlar ağın yerel varlığının tam atomik birimleridir. Her ağ ve cüzdan ayrı izlenir. Kapanış, bir sonraki UTC gününün başlangıcını hariç tutar. Bu sözleşme proxy'ye aittir. Vault sürümlerinin artan ve kesinleşmiş bakiye kesitini temsil ettiği kurumca doğrulanmalıdır.

## Kurulum

1. Gönderimleri durdurun. Eski UNKNOWN işlemlerini sağlayıcı kanıtı ile sonuçlandırın. Eski günleri bağımsız olarak mutabık hale getirin. V11 ve V12 sonrasında erişim izinlerini yenileyin. Göç öncesi kesinleşmeler için geriye dönük sürüm tahmini yapılmaz.
2. Her aktif cüzdana ayrı bir book_scope satırı tanımlayın. start_day izlenen ilk gün, opening ve start_version gün başında iki tarafın onayladığı bakiye ve sürümdür. Başlangıç kaydı değiştirilemez. Sonraki günlerde son MATCH devralınır. İlk gün, başlangıç kaydıyla çalışma mümkündür.
3. Risk yönetimi, firma ve ağ için [profil](behavior.md) tanımlar. Güncelleme sırasında ilgili tenant satırını FOR UPDATE ile kilitleyin ve revision artırın. İnceleme bekleyen emirlerde profil değişikliği tekrar onay gerektirir. Eski emirleri iptal edin veya sürelerinin dolmasını bekleyin.
4. custody.books.enabled=true ayarını tüm replikalarda aynı anda uygulayın. Üretim profili, gönderim için bunu ve SIEM'i zorunlu kılar. Eski replikaları trafiğe geri almayın. Geri dönüş gerekiyorsa gönderimler kapalı kalsın ve doğrulanmış yedekten ayrı kümeye dönülsün.

## Bağımsız kaynaklar

Kurumun muhasebe ve sağlayıcı bağlayıcıları ayrı kimliklerle çalışır. Platformun bu tablolara yazma yetkisi yoktur. Veriyi sağlayan ekipler kaynak kimliğini, kanıtın imzasını, tarihini, cüzdan ve ağını, tutar hassasiyetini ve eksiksizliğini yükleme öncesi doğrular. SHA-256 özetleri kanıtı arşivle ilişkilendirir. Proxy tek başına bir özetin gerçek bir belgeden geldiğini doğrulayamaz.

- Muhasebe sistemi book_close satırında closing, doğrulanmış toplam giriş credits, kesit provider_version ve bağımsız belgenin küçük harfli 64 haneli evidence_digest alanını sağlar. Aynı işlemde her gider için book_debit satırına operation_id, wallet, business_day, komut digest, amount ve gerçekleşen actual_fee yazar. Sıfır hareketli günlerde de kapanış gerekir.
- Diğer bağlayıcı provider_close tablosuna gün sonu units, provider_version ve kendi belgesinin evidence_digest alanını yazar. Güncel bakiye geçmiş günün kapanışı yerine kullanılamaz.
- Her aktarım READ COMMITTED altında ilgili tenant satırı kilitlenerek tek işlemde yapılır. Sadece açık gün düzeltilir. PostgreSQL tetikleyicileri kapanan güne ekleme, değiştirme ve silmeyi reddeder. Her bağlayıcıya sadece kendi tablolarında gereken hakları, tetikleyici için operation(id,firm), book_result(wallet,business_day,reason) okuma ve tenant kilitleme yetkisini tanımlayın. TRUNCATE, DDL veya tablo sahipliği vermeyin.

## Kontrol ve müdahale

Tarama açılıştan 30 saniye sonra başlar ve tur tamamlandıktan 60 saniye sonra yinelenir. Her tur cüzdan başına bir günü işler. Gün değişiminden başarılı kapanışa kadar transfer oluşturma ve gönderme durur. Mevcut emirlerin durum sorguları devam eder.

Her yerel kesinleşme önceki sürüm hariç, kapanış sürümü dahil aralıkta tek bir giderle eşleşir. Tutar ve komut özeti aynı olmalı, gerçekleşen ücret onaylanan tavanı aşmamalıdır. Açılışa girişler eklenip tutarlar ve ücretler düşülür. Sonuç hem muhasebe hem sağlayıcı bakiyesine eşit olmalıdır. Bu modelde harici gider, ücret iadesi veya desteklenmeyen hareketler ayrıştırılmadan otomatik kapatılamaz.

Risk rolü GET /v1/wallets/{id}/reconciliation ile son durumu okur. Aynı yola imzalı POST ve boş JSON nesnesi ile sıradaki gün yeniden kontrol edilir. Her yeni denemede yeni Idempotency-Key kullanın. current alanı tüm geçmiş günlerin kapandığını gösterir. Diğer risk kontrolleri ayrıca geçerlidir.

BOOK_BREAK alarmında SCOPE_REQUIRED için başlangıç kaydını, CLOSE_MISSING için eksik kaynağı, BAD_EVIDENCE ve STALE_CLOSE için kesitleri kontrol edin. UNRESOLVED durumunda sağlayıcıdan durum sorgulayın. DEBIT_MISMATCH ve BALANCE_MISMATCH için iki kaynağın bağımsız kayıtlarını inceleyin. Yanlış başlangıç veya kapanmış gün tespitinde firmayı dondurup inceleme başlatın. Operatör alındısı farkı kapatmaz. Manuel bakiye düzeltme veya zorla MATCH API'si yoktur.
