# Operasyon alarmları

AlertsMonitor her 15 saniyede bir tarama yapar. Önerilen başlangıç değerleri custody.alerts.poll-ms=15000, custody.alerts.unknown-seconds=300 ve custody.alerts.lag-seconds=120. Süreler kurumun onayladığı SLO değildir. Birikme halinde kategori başına turda en fazla 100 kaynak kaydedilir. Eski denetim kayıtları ilk geçişte alarm üretebilir. Anahtar kaynak başına benzersizdir. Ayrı HELD denetim kayıtları ayrı alarm sayılır.

- Firma risk görevlisi GET /v1/alerts ile öncelik sırasıyla en fazla 100 açık alarmı id, code, ref ve created alanlarıyla alır. Zaman Unix saniyesidir. UNKNOWN_TIMEOUT referansı işlem kimliğidir. FROZEN, UNFROZEN, BLOCKED, HELD, ANOMALY, RECONCILE_REQUESTED ve inceleme kayıtları denetim olayından gelir.
- Risk görevlisi POST /v1/alerts/{id}/ack çağrısını boş JSON nesnesi ve normal imza ve tekrar başlıklarıyla yapar. Başarıda id ve acknowledged=true döner. Tekrar aynı anahtarı kullanın. Başka firma veya kapalı alarm için 404 döner. Dondurma sırasında alındı verilebilir. Alındı, mali kesinleşme veya çözüm kanıtı değildir.
- ARCHIVE_DELAY yalnız arşiv dizini ayarlıysa üretilir. OUTBOX_DELAY ve QUARANTINE ile birlikte bunlar küresel kayıtlardır. Firma ekranlarında yer almaz. Yetkili işletim görevlisi bunları ops_alert tablosunda firm IS NULL koşuluyla inceler. Kaynak anahtarına erişimi özel izleme rolüyle sınırlandırın.
- custody.siem günlük kanalında yalnız id, code ve created bulunur. Günlük çağrısı sonrası logged_at yazılır. Süreç kesintisinde ikinci kayıt mümkündür. Toplayıcı alarm kimliği ile tekilleştirmelidir. Yerel günlük yazımı harici alıcı teyidi sağlamaz. Toplayıcı arızasında kalıcı ops_alert kayıtlarından karşılaştırma yapın.
- UNKNOWN_TIMEOUT için gönderimi tekrarlamayın. Yetkili mutabakat akışında sağlayıcı kanıtını doğrulayın. Kanıt eksikse blokajı koruyup operasyon sorumlusuna eskale edin. Geciken kuyruk ve arşiv için kaynak işlem ile kayıtları eşleştirin. Karantina gövdesini uygulama günlüklerine taşımayın.

Kurum ekibi alıcı, müdahale süresi, muhafaza ve eskalasyon politikasını tanımlamalı. İzole testte bir olayın kalıcı kayıtta tekilleştiğini ve toplayıcıya ulaştığını doğrulamalı. Harici teslim varsayılan olarak kapalıdır. [SIEM kurulumu](siem.md) ayrı yapılır.

Kritik denetim olayları için HELD ve BLOCKED kuyruğundan ayrı tarama kotası vardır. BOOK_BREAK, FROZEN, UNFROZEN, UNKNOWN_TIMEOUT ve ANOMALY kayıtları listeleme ve günlük aktarımında önceliklidir.
