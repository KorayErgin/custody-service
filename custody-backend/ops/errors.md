# Operasyon hata kataloğu

HTTP hata gövdesindeki error alanı makine tarafından okunabilir koddur. blocking yalnızca scope ile belirlenen kapsamda ilerlemenin durduğunu gösterir. Bir hatanın kesici olması bütün platformların otomatik dondurulması anlamına gelmez. Tanımsız kodlar INTERNAL olarak maskelenir.

- REQUEST ilgili isteği, OPERATION ilgili komutu, PLATFORM ilgili platformun mali yazmalarını sınırlar. NETWORK ve ASSET kendi kapsamlarındaki ilgili işlemi, WALLET ilgili bakiye veya kapanış kontrolünü sınırlar. EVENT yalnız hatalı olayı karantinaya alır.
- MONITOR bir gözlemdir. Örneğin UNKNOWN_TIMEOUT alarmının kendisi akışı kesmez. Asıl UNKNOWN sonucu yeniden gönderimi engeller. Benzer şekilde BALANCE_STALE özette bir uyarıdır. Harcamada doğrulanmış bakiye yine gerekir.
- retryable yalnız BACKOFF için açıktır. Gecikme ve deneme sayısı sınırlı tutulur. POST tekrarında aynı gövde, platform, aktör ve tekrar anahtarı kullanılır. Belirsiz bir dış gönderimde yalnız durum sorgulanır. SIEM tekrarı aynı bildirim kimliğini kullanır.
- FIX_INPUT girdinin düzeltilmesini, REAUTHENTICATE geçerli kimlik veya imza alınmasını, CHECK_ACCESS rol ve yetkinin kontrolünü, READ_STATE mevcut durumun okunmasını belirtir.
- REVIEW sorumlu operatör incelemesini, RECONCILE bağımsız kanıtla durum doğrulamasını, QUARANTINE olayın ayrılmasını, INVESTIGATE alarmın incelenmesini belirtir. Alarmı kapatmak esas engeli kaldırmaz.

## Kesici

| Kod | Kapsam | Eylem | Anlam |
|---|---|---|---|
| AMBIGUOUS_HEADERS | REQUEST | FIX_INPUT | Aynı başlık birden fazla kez gönderildi |
| INVALID_KEY | REQUEST | FIX_INPUT | Tekrar anahtarı eksik veya biçimi geçersiz |
| INVALID_LENGTH | REQUEST | FIX_INPUT | Gövde boyu eksik, tutarsız veya sınırın üzerinde |
| UNSUPPORTED_ENCODING | REQUEST | FIX_INPUT | İstek kodlaması desteklenmiyor |
| JSON_ONLY | REQUEST | FIX_INPUT | İçerik türü application/json olmalı |
| INVALID_JSON | REQUEST | FIX_INPUT | Geçersiz JSON, tekrarlanan alan veya eksik gövde |
| METHOD_NOT_ALLOWED | REQUEST | FIX_INPUT | HTTP yöntemi desteklenmiyor |
| NOT_ACCEPTABLE | REQUEST | FIX_INPUT | İstenen yanıt türü desteklenmiyor |
| FIELDS | REQUEST | FIX_INPUT | Alan eksik, fazla veya yanlış tipte |
| INVALID_CURSOR | REQUEST | FIX_INPUT | Sayfalama imleci bozuk |
| INVALID_MODE | REQUEST | FIX_INPUT | Cüzdan türü geçersiz |
| INVALID_TRANSFER | REQUEST | FIX_INPUT | Hedef veya tutar geçersiz |
| DECISION | REQUEST | FIX_INPUT | Karar değeri geçersiz |
| NOT_FOUND | REQUEST | FIX_INPUT | Kaynak yetkili kapsamda bulunamadı |
| NO_OPEN_ALERT | REQUEST | FIX_INPUT | Açık alarm bulunamadı |
| TOKEN_REQUIRED | REQUEST | REAUTHENTICATE | Bearer token eksik veya hatalı |
| INVALID_IDENTITY | REQUEST | REAUTHENTICATE | Kimlik beyanı geçersiz, süresi dolmuş veya pasif |
| CERTIFICATE_BINDING | REQUEST | REAUTHENTICATE | İstemci sertifikası token ile eşleşmiyor |
| UNEXPECTED_CHALLENGE | REQUEST | REAUTHENTICATE | Karar tokenı farklı bir yolda kullanıldı |
| MFA_REQUIRED | REQUEST | REAUTHENTICATE | Karara bağlı güncel MFA kanıtı eksik veya hatalı |
| SIGNATURE_REQUIRED | REQUEST | REAUTHENTICATE | İstek imzası yok |
| INVALID_SIGNATURE | REQUEST | REAUTHENTICATE | İstek imzası doğrulanamadı |
| SIGNER_MISMATCH | REQUEST | REAUTHENTICATE | İmzacı ve token kimliği veya platformu farklı |
| ROLE | REQUEST | CHECK_ACCESS | Rol bu işlemi yapamaz |
| TENANT | REQUEST | CHECK_ACCESS | Platform tanımlı değil |
| ROLE_REVOKED | REQUEST | CHECK_ACCESS | Yetki geçerliliğini yitirdi |
| NETWORK_DISABLED | REQUEST | CHECK_ACCESS | Ağ yetkisi tanımlanmamış |
| HOT_DISABLED | REQUEST | CHECK_ACCESS | Sıcak cüzdan politikası tanımlanmamış |
| IDENTITY_UNAVAILABLE | REQUEST | BACKOFF | Kimlik servisine erişilemiyor |
| SIGNATURE_VERIFIER_UNAVAILABLE | REQUEST | BACKOFF | İmza doğrulayıcıya erişilemiyor |
| AUDIT_UNAVAILABLE | REQUEST | BACKOFF | Ret kaydı yazılamadı |
| AUTHORITY_UNAVAILABLE | REQUEST | BACKOFF | Yetki tekrar doğrulanamadı |
| RECONCILIATION_OFFLINE | REQUEST | BACKOFF | Durum sorgu işçisi kapalı |
| RECONCILIATION_COOLDOWN | REQUEST | BACKOFF | Durum sorgusu çok yakın zamanda istendi |
| VAULT_OFFLINE | REQUEST | BACKOFF | Vault bağlantısı hazır değil |
| HOT_VAULT_OFFLINE | REQUEST | BACKOFF | Ayrı sıcak bağlantı hazır değil |
| POLICY_UNAVAILABLE | REQUEST | BACKOFF | Ripple Policy servisine erişilemiyor |
| POLICY_UNVERIFIED | OPERATION | REVIEW | Güncel ve işleme bağlı karar doğrulanamadı |
| RIPPLE_DECISION_ONLY | OPERATION | REVIEW | Finansal işlem onayı Ripple üzerinden yönetilir |
| CLIENT_NOT_ELIGIBLE | REQUEST | CHECK_ACCESS | Sadece kayıtlı maker API istemcileri engellenebilir |
| CLIENT_BLOCKED | REQUEST | CHECK_ACCESS | İstemci erişimi durduruldu |
| SCOPE_STOPPED | OPERATION | REVIEW | Kapsamda acil durdurma var |
| ADDRESS_BLOCKED | OPERATION | REVIEW | Adres için çıkış engeli var |
| RESERVE_FLOOR | WALLET | REVIEW | Minimum rezerv korunmalı |
| FROZEN | PLATFORM | REVIEW | Platformdaki yeni mali işlemler durduruldu |
| NOT_FROZEN | REQUEST | READ_STATE | Platform zaten açık |
| REQUEST_EXISTS | REQUEST | READ_STATE | Bekleyen istek var |
| KEY_CONFLICT | REQUEST | READ_STATE | Aynı anahtar başka isteğe bağlı |
| DUPLICATE_APPROVAL | REQUEST | READ_STATE | İkinci kez onay verilemez |
| STALE | REQUEST | READ_STATE | Durum, süre, politika veya özet değişti |
| WALLET_UNAVAILABLE | REQUEST | READ_STATE | Cüzdan etkin değil veya ağı uyuşmuyor |
| APPROVALS | OPERATION | REVIEW | Yeterli onay yok |
| CHECKER | OPERATION | REVIEW | Onaycıların bağımsızlığı veya yetkisi doğrulanamadı |
| SELF_APPROVAL | OPERATION | REVIEW | Talep sahibi kendi işlemini onaylayamaz |
| MAKER_INACTIVE | OPERATION | REVIEW | Talep sahibi artık yetkili değil |
| INTEGRITY | OPERATION | REVIEW | Kayıt ve kanıt bütünlüğü doğrulanamadı |
| LIMIT | OPERATION | REVIEW | Ücret dahil tek işlem veya günlük tavan aşıldı |
| VELOCITY | OPERATION | REVIEW | İşlem hızı aşıldı |
| INSUFFICIENT | OPERATION | REVIEW | Rezervasyonlardan sonra yeterli bakiye yok |
| RESERVATIONS_EXCEED_BALANCE | OPERATION | REVIEW | Rezervasyonlar güncel bakiyeyi aşıyor |
| BALANCE_UNVERIFIED | OPERATION | REVIEW | Bakiye kaynağı, sürümü veya zamanı doğrulanamadı |
| QUOTE_UNVERIFIED | OPERATION | REVIEW | Hedef ya da ücret teklifi doğrulanamadı |
| QUOTE_CHANGED | OPERATION | REVIEW | Onaylanan teklif değişti |
| POLICY_CHANGED | OPERATION | REVIEW | Politika değişti |
| ANOMALY_CONFIG | OPERATION | REVIEW | Risk profili eksik veya geçersiz |
| ANOMALY_PROFILE_CHANGED | OPERATION | REVIEW | Onaylanan risk profili değişti |
| ANOMALY_ACTOR_RATE | OPERATION | REVIEW | Aktör işlem sıklığı eşiği aşıldı |
| ANOMALY_SPLIT | OPERATION | REVIEW | Parçalı tutar eşiği aşıldı |
| ANOMALY_NO_DESTINATION_HISTORY | OPERATION | REVIEW | Onaylı hedef geçmişi yok |
| ANOMALY_DESTINATION | OPERATION | REVIEW | Hedef adresi veya sürümü değişti |
| ANOMALY_AMOUNT | OPERATION | REVIEW | Geçmiş tutar çarpanı aşıldı |
| ANOMALY_DEVIATION | OPERATION | REVIEW | Medyandan sapma eşiği aşıldı |
| ANOMALY_DRIFT | OPERATION | REVIEW | Kademeli tutar artışı saptandı |
| ANOMALY_SMALL_SERIES | OPERATION | REVIEW | Küçük transfer dizisi saptandı |
| AUDIT_MISSING | OPERATION | REVIEW | Arşivde gerekli dosya bulunamadı |
| AUDIT_MISMATCH | OPERATION | REVIEW | Arşiv ve işlem kayıtları uyuşmuyor |
| AUDIT_NOT_ARCHIVED | OPERATION | REVIEW | Arşivleme tamamlanmadı |
| RETENTION_UNVERIFIED | OPERATION | REVIEW | Bağımsız saklama kanıtı doğrulanamadı |
| UNCONFIRMED | OPERATION | RECONCILE | Kesin sonuç teyit edilmedi |
| UNBOUND_RESULT | OPERATION | RECONCILE | Sağlayıcı yanıtı komuta bağlanamadı |
| CONFLICTING_EVIDENCE | OPERATION | RECONCILE | Sağlayıcı kanıtları çelişiyor |
| REJECTION_UNPROVEN | OPERATION | RECONCILE | Kesin ret kanıtlanamadı |
| UNAVAILABLE | OPERATION | RECONCILE | Gönderim veya sonuç sorgusu başarısız oldu |
| UNKNOWN | OPERATION | RECONCILE | Sonuç belirsiz |
| BOOKS_DISABLED | WALLET | RECONCILE | Günlük defter kontrolü kapalı |
| BOOK_HOLD | WALLET | RECONCILE | Kapanış güncel değil |
| BOOK_VERSION_CONFLICT | WALLET | RECONCILE | Kapanış ve kesinleşme sürümleri çelişiyor |
| CUT_CONFLICT | WALLET | RECONCILE | Mühürlü kapanışla çelişki var |
| SCOPE_REQUIRED | WALLET | RECONCILE | Açılış kaydı eksik veya tarihi geçersiz |
| CLOSE_MISSING | WALLET | RECONCILE | Kapanış kaydı eksik |
| BAD_EVIDENCE | WALLET | RECONCILE | Kapanış kanıtı hatalı |
| UNRESOLVED | WALLET | RECONCILE | Çözülmemiş işlem var |
| STALE_CLOSE | WALLET | RECONCILE | Kapanış sürümü eski |
| DEBIT_MISMATCH | WALLET | RECONCILE | Harcama kayıtları eksik veya uyuşmuyor |
| BALANCE_MISMATCH | WALLET | RECONCILE | Kapanış bakiyeleri uyuşmuyor |
| SIZE | EVENT | QUARANTINE | Olay boyutu geçersiz |
| DOMAIN | EVENT | QUARANTINE | İzin verilmeyen domain |
| CROSS_DOMAIN | EVENT | QUARANTINE | Referans başka domainde |
| UNROUTABLE_DOMAIN | EVENT | QUARANTINE | Platform veya topic eşlemesi doğrulanamadı |
| SEQUENCE | EVENT | QUARANTINE | Sıra numarası geçersiz |
| SEQUENCE_CONFLICT | EVENT | QUARANTINE | Sıra numarası başka olayda kullanılmış |
| ID_CONFLICT | EVENT | QUARANTINE | Olay kimliği farklı içerikle tekrar geldi |
| UNKNOWN_TYPE | EVENT | QUARANTINE | Desteklenmeyen olay tipi |
| MALFORMED_EVENT | EVENT | QUARANTINE | Olay ayrıştırılamadı |
| UUID | EVENT | QUARANTINE | Kimlik biçimi geçersiz |
| ARRAY | EVENT | QUARANTINE | Dizi bekleniyor |
| ENUM | EVENT | QUARANTINE | Alan tanımlı değerlerden biri olmalı |
| LEDGER_ID | EVENT | QUARANTINE | Defter kimliği çok uzun |
| TEXT | EVENT | QUARANTINE | Metin bekleniyor |
| NUMBER | EVENT | QUARANTINE | Tam sayı bekleniyor |
| INTERNAL | OPERATION | REVIEW | Beklenmeyen veya sınıflandırılmamış hata |
| NODE_MISSING | NETWORK | REVIEW | Düğüm gözlemi yok |
| NODE_STALE | NETWORK | REVIEW | Düğüm gözlemi eski |
| NODE_INVALID | NETWORK | REVIEW | Düğüm verisi geçersiz |
| NODE_UNSYNCED | NETWORK | REVIEW | Düğüm ağ ile senkron değil |
| ASSET_NOT_CONFIGURED | ASSET | REVIEW | Varlık tanımı eksik |
| REBALANCE_ROUTE | OPERATION | REVIEW | İç transfer hedefi, adres veya rota sürümü doğrulanamadı |
| ASSET_STATE | ASSET | REVIEW | Varlık durumu istenen eyleme uygun değil |
| ASSET_IN_USE | ASSET | REVIEW | Varlık halen kullanımda |
| ASSET_CHANGE_PENDING | ASSET | REVIEW | Devam eden varlık değişikliği var |
| ASSET_CLEARANCE_REQUIRED | ASSET | REVIEW | Varlık çıkarma koşulları kanıtlanmadı |
| ASSET_INTENT_OFFLINE | ASSET | REVIEW | Intent bağlantısı hazır değil |
| INTENT_UNCONFIRMED | ASSET | RECONCILE | Intent teyit edilemedi |
| INTENT_UNKNOWN | ASSET | RECONCILE | Intent sonucu belirsiz |

## Kesici olmayan

| Kod | Kapsam | Eylem | Anlam |
|---|---|---|---|
| REVIEW_LEDGER | MONITOR | INVESTIGATE | Defter yapılandırması değişti |
| REVIEW_COMPLIANCE | MONITOR | INVESTIGATE | Uyum yapılandırması değişti |
| REVIEW_POLICY | MONITOR | INVESTIGATE | Sistem politikası değişti |
| REVIEW_TRUST | MONITOR | INVESTIGATE | Güven yapılandırması değişti |
| REVIEW_QUARANTINE | MONITOR | INVESTIGATE | Transfer karantinası incelenmeli |
| QUARANTINE | MONITOR | INVESTIGATE | Olay karantinaya alındı |
| ARCHIVE_DELAY | MONITOR | INVESTIGATE | Arşiv gecikti |
| RETENTION_DELAY | MONITOR | INVESTIGATE | Saklama teyidi gecikti |
| OUTBOX_DELAY | MONITOR | INVESTIGATE | Kafka gönderimi gecikti |
| UNKNOWN_TIMEOUT | MONITOR | INVESTIGATE | Belirsiz işlem süresi aşıldı |
| BOOK_BREAK | MONITOR | INVESTIGATE | Mutabakat farkı kaydedildi |
| ANOMALY | MONITOR | INVESTIGATE | Risk kontrolü ret alarmı |
| SIEM_POLL_FAILED | MONITOR | INVESTIGATE | SIEM işçisi görev alamadı |
| NO_ACK | MONITOR | BACKOFF | SIEM alındısı doğrulanamadı |
| TIMEOUT | MONITOR | BACKOFF | SIEM zaman aşımı |
| INTERRUPTED | MONITOR | BACKOFF | SIEM teslimi kesildi |
| TRANSPORT | MONITOR | BACKOFF | SIEM taşıma hatası |
| BALANCE_STALE | MONITOR | INVESTIGATE | İzleme için bakiye gözlemi eskidi |
| NODE_LAG_WARNING | MONITOR | INVESTIGATE | Düğüm gecikmesi uyarı eşiğini geçti |
