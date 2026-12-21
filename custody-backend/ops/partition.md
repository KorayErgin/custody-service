# PostgreSQL bağlantı kesintisi ve yeniden eşleşme

## Yerel prova

Şema hazırlığı JDK 21, Maven ve yerel bağımlılık önbelleğini gerektirir. Geçici hazırlık veritabanı yalnız 127.0.0.1:35432 üzerinde çalışır. Aynı portu kullanan diğer testleri sırayla çalıştırın.

Sadece izole test makinesinde, backend kökünde çalıştırın. Docker Compose v2, yerelde postgres:16-alpine imajı, Bash ve OpenSSL gerekir. Üretim Docker bağlamı kullanmayın. Kabuk izlemeyi kapalı tutun. İmajın kimliğini, kaynak revizyonunu, tarihi ve PASS satırlarını test raporuna ekleyin. Parola ve konteyner ortam dökümlerini paylaşmayın.

```sh
./ops/verify-partition.sh
```

[Betik](verify-partition.sh) tek kullanımlık proje, [kapalı ağ](compose.failover.yml), ayrı PG işlemleri, rastgele parolalar ve Flyway ile hazırlanan güncel şemayı kullanır. Fiziksel kopya rolü yalnız oturum ve replikasyon haklarına sahiptir. Kurulum ve iç gözlem için test kümesinin postgres hesabı kullanılır. Dış port açılmaz. Ağ ayrılmadan önce bileşenlerin geçici projeye ait olduğu denetlenir.

1. Yazıcı, kesinti öncesi kontrol kaydını remote_apply ile işler. Kayıt kopyada okunmalıdır.
2. Sadece kopyanın ağ bağlantısı kesilir. Yazıcı aktif replikasyon görmemeli, kopya kurtarma ve salt okuma kipinde kalmalıdır.
3. Tek bir sentetik komut yazıcıya verilir. Aynı veritabanı işlemi UNKNOWN, 61 birimlik tutar ve ücret, audit, inbox ve bekleyen outbox kaydı içerir. İstemci yanıt almadan SyncRep durumunda en az iki saniye beklemeli, yeni kayıt kopyada görünmemelidir.
4. Ağ geri bağlanır. Aynı istemci bağlantısında tek teyit gelmeli, iki düğümde kontrol kaydı ve yeni kayıt kümesi tam birer defa gözlenmelidir. Standby rolü değişmemelidir. İkinci PASS satırı yeniden bağlantı ve doğrulama ile kesinti başlangıcından son kontrole kadar süreleri saniye çözünürlüğünde verir.

## Durdurma ve kurtarma

Başarılı kabul için üç PASS ve sıfır çıkış kodu gerekir. Kurulumda servis başına 90 saniye, bağlantı kaybı gözleminde 20 saniye, beklemeyi algılamada 12 saniye ve yeniden bağlanmada 35 saniye yerel kontrol sınırı bulunur. Tek SQL istemcisinin üst sınırı 60 saniyedir. Docker altyapısı takılmasına karşı çalıştırıcı ayrıca toplam görev süresi sınırı koymalıdır. Bunlar kurumsal RTO veya RPO değerleri değildir.

Eksik teyit, erken başarı, rol değişikliği, kayıt farkı veya süre aşımında geçişi durdurun. Prova çıkarken geçici SQL istemcisi, proje ve birimleri temizler. Ani makine kaybında kalan kaynakları yalnız kaydedilmiş geçici proje etiketiyle kontrol edin. Test verisi atılabilir. Üretim verisine bu temizlik uygulanamaz.

Operasyonda pg_stat_replication içindeki beklenen eşzamanlı kopya kaybı, SyncRep bekleme yaşının kurum sınırını geçmesi veya ikinci yazıcı görülmesi alarm gerektirir. Yeni gönderimleri durdurun. Yazıcıya erişim kaybı eski yazıcının kapandığını kanıtlamaz. Tek yazıcı ve kayıt bütünlüğü doğrulanmadan yükseltme ya da gönderim yapmayın. Belirsiz komutları özgün kimlikleriyle durum sorgusuna alın. [Kontrollü yazıcı geçişi](failover.md) ile [yedekten dönüş](recovery.md) ayrı deneylerdir.

İstemci işlem tamamlanırken bağlantısını kaybederse yerel kayıt kesinleşmiş olabilir. Prova SQL istemcisini bağlı tuttuğundan bu durumu kapsamaz. Tek makinedeki bu ölçüm gerçek ikinci saha, otomatik lider seçimi, brokerlar, Vault veya uygulamanın bağlantı havuzu için kanıt sağlamaz.
