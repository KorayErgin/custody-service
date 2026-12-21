# A18B · Varlık dengesi · 22 Aralık 2026

## Karar

Risk ekibi `GET /v1/operations/balances` ile kendi platformunun etkin cüzdanlarını ağ ve cüzdan türüne göre izler. Bearer token ve `risk` rolü gerekir. Platform kimliği doğrulanmış aktörden gelir. İstek parametresi, ek Vault çağrısı ve yazma işlemi yoktur. Yalnızca Ledger.NETWORKS içinde tanımlı yerel varlıklar gösterilir. Yeni varlık intent’i kendi başına bakiye yaratmaz.

```text
VaultPort → Ledger.available → operation üzerinde son doğrulanmış gözlem
Transfer rezervasyonları → operation üzerinde açık tutarlar
Her iki kayıt → tek SQL sorgusu → platformun risk ekranı
```

Kaynaklar [Ledger.available](../src/main/java/studio/custody/core/Ledger.java), [V18](../src/main/resources/db/migration/V18__operations.sql) ve [AssetBalanceApi](../src/main/java/studio/custody/core/BalanceQuery.java). Yerel kayıtlar her cüzdan için ayrı zamanlarda alınmış olabilir. Canlı sağlayıcı sorgularını tek API çağrısında çoğaltmak yerine PostgreSQL üzerindeki son doğrulanmış gözlemler seçildi. Bu yaklaşım tek sorguda tutarlı rezervasyon görünümü verir. Sağlayıcı gözlemlerinin aynı anda gerçekleştiğini garanti etmez.

## Sözleşme

HTTP 200 yanıtı ağ ve tür sırasındadır. Etkin cüzdan yoksa boş dizi döner.

```json
[
  {"network":"bitcoin","asset":"BTC","mode":"cold","active_wallets":2,
   "stale_wallets":0,"units_atomic":"100","reserved_atomic":"17",
   "available_atomic":"83","oldest_observed_at":1800000000,"warning":null},
  {"network":"bitcoin","asset":"BTC","mode":"hot","active_wallets":1,
   "stale_wallets":1,"units_atomic":null,"reserved_atomic":"5",
   "available_atomic":null,"oldest_observed_at":null,"warning":"BALANCE_STALE"}
]
```

Atomik tutarlar tam sayı metnidir. Her cüzdanda SETTLED, REJECTED ve EXPIRED dışındaki transferlerin tutar ve ücreti rezerve sayılır. UNKNOWN rezervasyonu tutulur. Kullanılabilir tutar doğrulanmış toplamdan rezervasyonların çıkarılmasıyla hesaplanır. Farklı ağlar, varlıklar ve türler toplanmaz. En eski gözlem Unix saniyesidir. Herhangi bir zaman eksikse alan null olur.

## Hata sınırları

| Durum | Davranış |
|---|---|
| Risk rolü yok | ROLE ile HTTP 403 |
| Gözlem eksik, gelecekte, 30 saniyeden eski, gereken sürümden düşük veya aynı cüzdandaki rezervasyonu karşılamıyor | İlgili grupta BALANCE_STALE uyarısı. Toplam ve kullanılabilir tutar null. Rezervasyon ve diğer gruplar görünür |
| Tanınmayan ağ veya geçersiz rezervasyon tutarı | INTEGRITY ile HTTP 409 |
| Veritabanı kullanılamıyor | Başarılı boş yanıt üretilmez |

Örneğin bir cüzdanda 3 birim ve 6 birim rezervasyon, diğerinde 20 birim varsa toplam üzerinden 17 birim kullanılabilir göstermek hatalıdır. Kontrol cüzdan bazında yapılır. Uyarı izlemeyi kesmez. Transfer yetkisi canlı bakiye ve mevcut risk kontrollerine bağlıdır. Görünüm, hesaptan kaldırma için sıfır bakiye kanıtı sağlamaz.

## Geçiş ve doğrulama

V18 öncesi gözlemlerin tarihi bilinmediğinden ilk doğrulanmış okumaya kadar eski sayılır. Geri dönüşte görünümün kullanımı durdurulabilir. Geçmişi korumak için sütunu silmeyin. Eski bir yazar devreye girerse yeni görünümü, gözlemler doğrulanana kadar kapalı tutun. Veri hacmi, yenileme sıklığı ve gecikme hedefi belirtilmedi. Büyük platformlarda sorgu planı ve gecikme gerçekçi izole veriyle ölçülmelidir.

[AssetBalanceIT](../src/test/java/studio/custody/core/AssetBalanceIT.java) sabit saatli sentetik PostgreSQL senaryolarında iki platformu, iki ağı, iki türü, kesin tam sayı hesabını, rezervasyonları ve geçersiz gözlemleri sınar.
