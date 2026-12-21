# Operasyon API’leri · 0.15.0

Her yol, doğrulanmış platform kimliğini kullanır. Her POST için imza ve Idempotency-Key gerekir. V18–V25 tabloları şema sahibi tarafından kurulmalı ve runtime-grants.sql yeniden uygulanmalıdır. Eski işçileri kapatın. Yeni asset kayıtlarını eski sürüm güvenli biçimde işleyemez. Geri dönüşte önce yazmaları durdurun ve tüm belirsiz kayıtları güncel işçiyle mutabık hale getirin.

| Yöntem ve yol | Rol | Anlam |
|---|---|---|
| GET /v1/operations/balances | risk | [Son doğrulanmış bakiye ve açık rezervasyonlar](balances.md) |
| GET /v1/operations/nodes | risk | Platformdaki her ağın son güvenilir gözlemi |
| GET /v1/operations/errors | risk | [Hata kodları, kapsam, tekrar ve müdahale](errors.md) |
| POST /v1/operations/asset-intents | maker | İlk intent için onaya talep gönder |
| GET /v1/operations/asset-intents/{id} | platform rolleri | Onay, belirsizlik ve kabul durumunu oku |
| POST /v1/operations/asset-intents/{id}/decisions | eski test | Ripple modunda kabul edilmez |

## Varlık değişikliği

```json
{"network":"ethereum","mode":"cold","asset":"TEST","action":"ADD"}
```

Aynı alanlar ve REMOVE eylemi çıkarma talebi açar. Ağ yedi kayıtlı ağdan biri olmalıdır. Varlık kodu platform, ağ ve tür kapsamında kurumun önceden kaydettiği değişmez anahtardır. Yeni bir token kaydına izin verilmesi token transferi veya bu token için bakiye takibini etkinleştirmez. Aynı sembole sahip iki token için ayrı sabit kurum kodu kullanın.

1. Bağımsız yönetici vault_domain ve asset_control üzerinden alan, cüzdan türü, varlık, etkinlik ve sürümü tanımlar. Harici şablonu, ticker veya kontrat kimliğini ve koruma sınırlarını bu kayda bağlar. Eşleme değişirse sürüm monoton artar. İstemci ham Harmonize gövdesi, domain veya kontrat adresi gönderemez.
2. Maker READY kaydı alır. Bu kayıt ilk talebin iletim sırasını gösterir. Kural ve kararları [Ripple Policy görünümünden](control-desk.md) izleyin.
3. REMOVE için clearance_at son 30 saniyede, ilgili domain ve varlık için bağımsız olarak doğrulanmış sıfır maruziyet gözlemidir. Toplam, bloke, rezerve, karantina ve açık işlemler kapsanmalıdır. Her değişiklikte önceki teyidi temizleyin. Yerel doğal varlık için tüm etkin cüzdanların güncel sıfır bakiyesi ve açık komut bulunmadığı ayrıca aranır. Yeni talepler ile yerel finansal yazmalar tenant kilidini paylaşır. Dış sistemde yeni hareketi engelleme ve sıfır maruziyeti atomik doğrulama bağlayıcı sahibindedir.
4. İşçi UNKNOWN durumunu kalıcılaştırdıktan sonra ilgili VaultPort.assetIntents().create komutunu bir kez çağırır. Kurum bağlayıcısı yetkili şablonu POST /v1/intents ile göndermeli, komut UUID’sini requestId olarak kullanmalı ve yanıtı doğrulamalıdır. Varsayılan bağlayıcı kapalıdır. Kurulan ürünün varlık kaldırma komutu ve node kaynağı kurum tarafından doğrulanmalıdır. Paylaşılan ticker silme ve intent yürütme bu API’nin kapsamı dışındadır.
5. Eşleşen 202 makbuzu ACCEPTED oluşturur. Yanıt belirsizse yalnız lookup yapılır. Risk kullanıcısı /v1/reconciliations üzerinden durum kontrolünü öne alabilir. Sağlayıcıdaki olumsuz sonuç veya belirsizlik çözülemiyorsa kilit korunur. Yeni anahtarla ikinci intent göndermeyin.
6. ACCEPTED ilk talebin alındığını gösterir. Kurumun bağımsız doğrulayıcısı nihai sonucu gördüğünde tenant kilidi altında tek veritabanı işleminde asset_control sürüm ve durumunu günceller, asset_resolution kaydına komut kimliğini, yeni sürümü, uygulandı bilgisini ve saklanan kanıtın özetini yazar. Bu tablolar çalışma rolüne salt okunurdur. Sadece sürüm artırmak kilidi açmaz. Kurum kanıtının gerçekliği bu serviste doğrulanmaz. GET durumu ilk talebin makbuzunu göstermeye devam eder.

## Node ve bakiye kaynağı

Bağımsız gözlemci her platform ve ağ için node_snapshot içine güvenilir yerel height, bağımsız referans tip, syncing, observed_at, max_lag ve max_age sağlar. Zamanlar UTC epoch saniyedir. Yükseklikler aynı zincir ve aynı ölçü biriminden gelmelidir. Ağ için birden çok node varsa seçme ve birleştirme gözlemcinin sorumluluğundadır. Yetkisiz istemcinin telemetri yükleyeceği bir POST yoktur.

| Durum | Davranış |
|---|---|
| SYNCED | Yükseklikler eşit ve gözlem güncel |
| NODE_LAG_WARNING | Fark pozitif ancak eşik içinde, yazmalar devam eder |
| NODE_UNSYNCED | Node senkronize oluyor veya fark eşiği aşmış |
| NODE_INVALID | Sıfır yükseklik, tutarsız referans veya gelecek tarih |
| NODE_STALE | Gözlem ağın yaş sınırını aşmış |
| NODE_MISSING | Gözlem yok |

Son dört durum ilk intent’i ve üretimde ilgili ağın yeni cüzdan ve transfer yazmalarını engeller. Okuma, dondurma ve belirsiz gönderimlerin durum sorgusu açık kalır. İzole eski testlerde eksik node verisi yalnız cüzdan ve transfer yollarında tolere edilir. Üretim dışı ortamda da zorunlu kılmak için custody.nodes.required=true kullanın.

Bakiye özeti anlık toplu Vault sorgusu çalıştırmaz. GET /v1/wallets/{id}/balance ve transfer kontrolleri doğrulanmış yerel gözlemleri günceller. Düzenli yenilemeyi kurumun yetkili izleme işi sağlamalıdır. 30 saniyeyi aşan veya eksik gözlemde ilgili grup için kullanılabilir tutar null kalır.

## Kaynak ve kapsam

Yerel Vault 1.43.11 sözleşme özetinde createIntent ve getRequestState ayrı işlemlerdir. CreateTicker ve UpdateTicker şemalarının yalnız özetleri vardır. Kurulu sürüme özel güvenilir şablon ve node protokolü olmadan canlı uyumluluk iddiası yoktur.
