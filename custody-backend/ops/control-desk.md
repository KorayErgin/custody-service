# Custody operasyonları · 0.15.0

## Onay sorumluluğu

Finansal talepte maker, yerel güvenlik kontrollerinden sonra READY alır. Gönderim çalışanı yetki, bakiye, durdurma, ek limit ve arşivi yeniden kontrol eder. İlk yazmadan önce UNKNOWN kalıcı olur. Yeni cüzdan ve transferler yalnız PolicyIntentPort.initiate yolunu, varlık ekleme ve çıkarma ilk AssetIntentPort.create yolunu kullanır. Kurum bağlayıcısı sunucuda doğru firmayı, domain'i ve talep kimliğini eşlemelidir. Eski doğrudan submit yolu yalnız eski regresyon testlerinde etkindir. Üretimde ve demoda legacy-test kabul edilmez.

Uzak sistemin talebi alması, onay ve zincirde kesinleşme ayrı olaylardır. İlk makbuz gönderim tekrarına izin vermez. İşlem sonucu VaultPort.status veya AssetIntentPort.lookup ile sorgulanır. Nihai ret için komutla eşleşen, yeniden yürütmenin olanaksızlığını doğrulayan kanıt gerekir. Cüzdan reddinde hesap oluşturulmadığı ayrıca kanıtlanır. Belirsizlikte rezerv korunur. Gönderildikten sonra proxy işlemi geri alamaz.

Finansal işlemlerde gereken roller, sıralama, yeter sayı ve kararlar Ripple Policy'den okunur. Yerel değişiklik talepleri ve platform dondurmasını kaldırma proxy yönetim işlemleridir. Bu iki akışta talep sahibinden ayrı iki kişi, işleme bağlı MFA ve 900 saniyelik süre korunmuştur.

## İşlem anında okuma

[Resmî Vault 1.43 OpenAPI](https://docs.ripple.com/products/custody/v1.43/reference/api/openapi) ile eşleme aşağıdaki sırayı izler. Sürüm, doküman yolundadır. Kaynakların HTTP öneki /v1'dir.

1. Tarayıcı, kendi origin'indeki GET /bff/operations/policy/{id} yoluna yerel işlem kimliğiyle gider. BFF oturumu, görüntülenen platform önkoşulunu ve okuma yetkisini doğrular.
2. Backend firmaya ait komutu bütünlük kontrolünden geçirir. Kurumun PolicyTransport.Trust.resolve bileşeni komut ve digest ile bağlı domain, request UUID ve izinli domain kümesini verir. Bu değerler tarayıcıdan alınmaz.
3. GET /v1/domains/{domainId}/requests/{requestId} yanıtı intent referansını verir. Succeeded tek başına onay anlamına gelmez.
4. GET /v1/domains/{domainId}/intents/{intentId} içindeki data.state.progressPerPolicy üzerinden adımlar ve kararlar alınır. Her başvuru için GET /v1/domains/{domainId}/policies/{policyId} çağrılır ve revision eşleşmesi aranır. RoleQuorum, And ve Or korunur. Bileşik ifadede tek sayı gösterilmez.
5. GET /v1/domains/{domainId}/intents/{intentId}/remaining-users yalnız açık adımda karar verebilecek kişilerdir. Domain ve kullanıcı kimliği gösterilir. Tüm adayların onayı gerekmez.
6. İkinci intent okuması ile görünüm tutarlılığı kontrol edilir. Getirilen durum hiçbir finansal işlemi sonuçlandırmaz. Yanıt ve zaman hatalarında eski onay gösterilmez. UI 30 saniyede görünümü geçersiz kılar.

Kurum Spring yapılandırmasında güvenilen HTTPS origin, kurumsal TLS bağlamı ve Trust bileşeniyle bir PolicyReader tanımlamalıdır.

```java
@Bean
PolicyReader ripplePolicy(Clock clock, PolicyTransport.Trust trust, SSLContext tls,
        @Value("${custody.vault.origin}") URI origin) {
    return new Ripple143PolicyReader(new PolicyTransport(origin, tls, trust), clock);
}
```

Trust.bearer işlem kapsamındaki kısa ömürlü tokenı sağlamalıdır. Trust.verified gelen ham yanıtı kurumun sabit güven kökü ve iletişim sözleşmesine göre doğrulamalıdır. Yanıtın kendi signingKey alanı güven kökü değildir. Demo okuyucu ve kimlikler test kaynaklarındadır. Erişim bilgilerini kaynak depoya veya tarayıcıya koymayın. HttpClient yönlendirmeleri ve ortam proxy'si kapalıdır. Okuma başına üst sınır 1 MiB ve iki saniye, BFF toplam bekleme bütçesi sekiz saniyedir.

## Yerel kontroller

- Firma dondurma, ağ, varlık, cüzdan, sıcak veya soğuk tür ve tüm çıkışlar için durdurma ayrı ayrı izlenir. Anlık durdurma diğer firmaları etkilemez. Kapsamı yeniden açmak için özgün durdurma kimliğiyle RELEASE talebi gerekir.
- SINGLE_LIMIT, DAILY_LIMIT ve MIN_RESERVE kaynak ağ ve tür için atomik birimlerdir. Ana limitler ayrıca geçerlidir. HOT_TARGET kullanılabilir sıcak ve soğuk bakiyeler üzerinden bir öneri hesaplar. Ücret ve minimum rezerv talep anında yeniden denetlenir.
- DENY_ADDRESS eşleşmesi kanonik sağlayıcı adresine dayanır. ALLOW_ADDRESS yalnız yerel engeli kaldırır. Bağımsız olarak tanımlanmış kurum adresi ve rota kontrolü devam eder. Harf duyarlı ağlarda büyük/küçük harf ayrımı yapmayan karşılaştırma ek ret üretebilir.
- BLOCK_CLIENT yalnız platform_identity içinde kayıtlı maker istemcisinde kullanılabilir. Yetki yönetimi kimlik sistemindedir. Risk ve checker hesapları bu işlevle kilitlenemez.
- Talep anahtarı sekme, oturum ve platform kapsamında en fazla 24 saat izlenir. GET /v1/operations/receipts/{id} ilk yerel kabulü verir. found=false, aktarımın kesin reddedildiğini kanıtlamaz. Yanıt kaybında yeni anahtar kullanmayın. Tarayıcı verisi silinirse operasyon kayıtları üzerinden inceleyin.
- Vaka notları ve kararlar kalıcıdır. Notlara sır veya kişisel veri yazmayın. Vardiya raporu son kesit ile sınırlıdır. Herhangi bir kaydı kapatmak asıl transfer engelini kaldırmaz.

## Geçiş ve geri dönüş

1. Yazma ve gönderimi kapatın. Eski PENDING ve READY kayıtlarını inceleyin. Eski emirleri yeni policy talebine otomatik dönüştürmeyin. Belirsiz işlemleri önce bağımsız biçimde mutabık kılın.
2. Ayrı şema rolüyle V20–V28 ve [çalışma rolü izinlerini](runtime-grants.sql) uygulayın. Tüm çalışanları birlikte güncelleyin. Eski bir gönderim çalışanı yeni READY kayıtlarını okumamalıdır.
3. Her aktif cüzdan için bağımsız yönetici book_scope ve custody_close_required başlangıcını kurmalıdır. custody_close içinde CHAIN ve PLATFORM kapanışları aynı UTC günü, cüzdan, kesinleşme kesiti ve sağlayıcı sürümüne bağlanır. Dört farklı kanıt gerekir. Gönderim için üretimde dört kaynak zorunludur. Kapanmış günün kanıt satırları PostgreSQL tetikleyicisiyle korunur.
4. Bağımsız toplayıcılar chain_observation ve system_observation tablolarını sağlar. Teyit, reorg, gas, kuyruk ve kurtarma gözlemleri bilgilendiricidir. Eksik veya eski ölçüm sağlıklı kabul edilmez. Uygulama çalışma rolü bu kaynaklara yazamaz.
5. Önce izole kimlik ve bağlantı denemelerini tamamlayın. Geri dönüşte gönderimi kapalı tutun, yeni makbuz ve rezervleri kaybetmeden iki sürümü mutabık kılın. Tabloları silmeyin. Üretim dağıtımı ayrı onay gerektirir.

## A24 işletim koşulları

- Backend üretim profili yalnız `prod` olmalıdır. `production` ile başlatma reddedilir. BFF kurum bileşeni `SessionSigner.readRole` içinde tek yetkili rolü sunucu oturumundan çözmeli ve `authorize` her isteği yeniden yetkilendirmelidir. Kimlik değiştiğinde oturum kimliğini yenileyin. Tarayıcıdan rol kabul edilmez.
- Maker cüzdan özetlerini, izinli rotaları ve varlıkları görür. Checker bekleyen yerel kararları görür. Geçmiş ve Ripple politika ekranları risk rolüne aittir. Eski sahiplik kanıtsız makbuzları sadece risk rolü okuyabilir.
- V23 öncesi `select lower(request_id), count(*) from policy_receipt group by lower(request_id) having count(*)>1` boş dönmelidir. Kimlik tekilliği tüm sağlayıcılar için uygulanır. Eski domain bilgisi eksik ya da çelişkili UNKNOWN kayıtları bloke kalır. Kurum doğrulamasıyla geçiş öncesinde açık talepleri uzlaştırın. Makbuz üretmeyin ve tekrar göndermeyin.
- `Ripple143Intents` yalnız hesap ve transfer için ilk intenti oluşturur. Yetkili kurum adaptörü `VaultPort.policyIntents()` ile bileşeni döndürür. HTTPS origin, TLS, anahtar stratejisi, kimlik, kullanıcı imzası ve yanıt doğrulaması kurumdan sağlanmalıdır. Otomatik etkinleştirme yoktur. Varlık ekleme ve kaldırma şablonları bağımsız AssetIntentPort sözleşmesinde kalır.
- V24 ile bağımsız toplayıcı, hedef alacağı kesinleşince rebalance_credit tablosuna işlem, hedef, UTC günü, atomik tutar, komut özeti ve bağımsız kanıt özetini ekler. Uygulama yalnız okur. V25 kapanan güne eklemeyi engeller. Farklı günlerde kesinleşen iki bacak için REBALANCE_UNMATCHED açık kalır. Sahte alacak üretmeden finans ekibine iletin.
- V25 önceki kapanışları değiştirmez. Yeni dört kaynaklı sonuçlarda kaynak adları, özetleri, cüzdan, UTC günü ve kesim sürümü bağlanır. Aynı sürümde farklı bakiye gelirse yeni bir sürüm doğrulanana kadar kullanılabilir tutar gösterilmez.

## V26–V28 geçişi

- [V26 kanıt düzeltmesini](credit-evidence.md) bakım penceresinde uygulayın. V28 iç transferin kayıtlı iki tarafını işlem sonunda birlikte denetler. Eski tek taraflı kapanışları incelemeye ayırın. Geçmiş mühürleri açmayın.
- V27 öncesi her etkin ağ ve cüzdan modu için yerel varlığın asset_control ve vault_domain eşlemesini doğrulayın. Uygulama rolü için runtime-grants.sql dosyasını yeniden uygulayın. Eski çalışanlarla eşzamanlı gönderim açmayın.
- Kurum adaptörü PolicyIntentPort.domain ile güvenilir rotayı döndürür. Ripple143Intents.Institution.recoveryReads doğrulanmış, önbelleksiz GET erişimi sağlamalıdır. Kaybolan 202 için policy_dispatch içindeki sabit bağ kullanılır. Sağlayıcı request ve intent kanıtı doğrulanmadan status işlemi sonuçlandıramaz.
- policy_receipt_hold kaydı çelişkiyi gösterir. Otomatik çözülmez. Olay kaydı açın ve sağlayıcı kanıtını bağımsız inceleyin. V27 öncesi bağsız UNKNOWN için bugünkü rotadan bağ türetmeyin, elle makbuz üretmeyin ve yeniden göndermeyin.
