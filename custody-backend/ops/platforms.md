# 0.12 · Çok platformlu sıcak ve soğuk cüzdanlar

Her trading platformuna bir benzersiz `firm` verilir. Aynı şirkette iki ayrı platform varsa iki kimlik gerekir. Tek Spring servisi, PostgreSQL ve olay köprüsü kullanılır. Ayrım uygulama ve ilişkisel veri kısıtlarıyla sağlanır. İşletim sistemi, ortak veritabanı yöneticisi ve güvenilir proxy çalışma hesabı güven sınırının içindedir. Ayrı veritabanı veya ayrı altyapı zorunluysa platformları farklı kurulumlarda çalıştırın.

## İstek ve işlem akışı

1. Güvenilir kimlik sağlayıcının tokenındaki `firm` ve kullanıcı kaydı eşleşmelidir. POST imzacısı bu platform ve aktöre bağlıdır. Her platforma ayrı imza anahtarları ve kimlik kayıtları verin. Aynı tekrar anahtarını farklı platformlar kullanabilir.
2. `POST /v1/wallets` için `{"network":"bitcoin"}` soğuk cüzdan, `{"network":"bitcoin","mode":"hot"}` sıcak cüzdan açar. Tür büyük/küçük harfe duyarlıdır. Yanıttaki payload JSON metninde mode bulunur. ACTIVE sonrasında bakiye okunur.
3. `POST /v1/transfers` örneği `{"wallet":"<32 hex>","network":"bitcoin","destination":"online","amount_atomic":"9"}`. Kaynak cüzdan platforma ait ve etkin olmalıdır. Gövdeye firm veya mode eklenemez. Hedef, ilgili politikada tanımlı takma addır. Serbest adres veya otomatik sıcak cüzdan dolumu sunulmaz.
4. Sıcak işlem özeti hem platform hem sıcak politika sürümünü içerir. Türsüz eski transfer yalnızca soğuk olarak doğrulanır. Mevcut soğuk transfer biçimi korunur. 0.15 ile her iki yolda finansal onaylar Ripple Policy üzerinden takip edilir. Platformun dondurulması iki türü de durdurur.
5. Teklif, bakiye, gönderim ve UNKNOWN durum sorgusu aynı türden geçer. Belirsiz sonuçta yeniden gönderim yapılmaz. Her cüzdanın rezervasyonları ve günlük defter kapanışları ayrıdır. Denetim API'sindeki seq yalnız platform içi sıradır. Global arşiv sıra numarası iç sistemde kalır.

## İşletmeci ayarları

`policy` platform ve ağ için ortak işlem, günlük tutar ve hız tavanını ve soğuk hedefi belirler. Sıcak tarafta ayrıca `hot_policy` hedefi, ücret dahil limitleri ve hızı uygulanır. Aktör davranışı platform ve ağ genelinde, tutar geçmişi cüzdan bazında izlenir. Sıcak akışta ayrı çalışan otomatik onay yoktur. Mevcut maker ve checker rolleri etkinleştirilen iki türde de geçerlidir.

Örnek yalnızca izole test içindir. Üretim limitleri kurum tarafından belirlenir.

```sql
INSERT INTO tenant(firm) VALUES ('demo-a'),('demo-b');
INSERT INTO policy VALUES ('demo-a','bitcoin','offline',100,500,10,1),
                          ('demo-b','bitcoin','reserve',80,300,8,1);
INSERT INTO hot_policy VALUES ('demo-a','bitcoin','online',20,60,3,1);
INSERT INTO platform_topic VALUES ('demo-a','demo.a.events'),('demo-b','demo.b.events');
```

Bu örnekte B yalnızca soğuk cüzdan açabilir. B için aynı ağda bağımsız hot_policy eklenince ayrı sıcak bağlantı gerekir. Politika yönetimi sırasında tenant satırını FOR UPDATE ile kilitleyin, ilgili revision değerini monoton artırın. Sıcak yetkiyi kapatırken önce dondurun, bekleyenleri ve UNKNOWN kayıtlarını inceleyin. Mevcut sıcak bakiyeyi ve belirsiz sonuçları izlemek için bağlayıcıyı koruyun.

## Geçiş ve geri dönüş

- V16 kontrollerini koruyun. Eski köprüde yeni girişi durdurun ve bekleyen yayın sayısını sıfıra indirin. Tüm eski okuyucuları ve göndericileri kapatın. Yedeği doğrulayın. Karma sürüm çalıştırmayın.
- Şema sahibi V17'yi ve güncel runtime-grants.sql izinlerini uygular. Eski kayıtların türü cold olur. Her domain tek platforma ve tek türe bağlanır. Aynı domaini yeniden kullanmayın. [Olay köprüsü](routing.md) geçişini ve platform bazlı Kafka ACL testlerini tamamlayın.
- Bağlayıcı sahibi her platform ve ağ için ayrı sıcak VaultPort.hot(firm,network) rotasını sağlamalıdır. Eksik sıcak politika 403, eksik bağlantı 503 verir. Soğuk bağlantıya otomatik geçiş yoktur. Vault143.Binding içindeki mode ve vaultId güvenilir kurum ayarından gelir. Anahtar stratejisi, domain, hesap ve yetkilerin gerçek Vault sürümüyle doğrulanması ve Thales Luna bağlantısı entegrasyon sahibindedir.
- Geri dönüş öncesi yeni yazmaları durdurun. Sıcak hareket başladıysa eski sürümü açmayın. Güncel okuyucuyla mutabakatı tamamlayıp ileri düzeltme uygulayın. Yedek geri yükleme sonrası harici komutları karşılaştırmadan göndericiyi açmayın.
