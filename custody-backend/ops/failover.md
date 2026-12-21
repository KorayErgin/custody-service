# PostgreSQL senkron kopya ve yazıcı geçişi

## Amaç ve sınır

Bu prova, yazıcının durdurulduğu kontrollü geçişte sentetik bir işlemin ve bekleyen olayın kopyada kalmasını sınar. Aynı yerel Docker makinesinde iki PostgreSQL 16 süreci çalışır. Uygulama bağlantı havuzu, gerçek Vault, broker kümesi, üretim veritabanı ve ikinci saha kapsam dışındadır. Otomatik seçim veya ağ bölünmesinde çift yazıcı engeli bu deneyle kanıtlanamaz.

## Yerel çalıştırma

Backend kökünde Docker Compose v2, Bash, OpenSSL ve yerelde hazır postgres:16-alpine imajı gerekir. Kurumun canlı Docker bağlamını kullanmayın. Prova sırasında oturum çıktısına gizli değerleri yazdıran kabuk izlemeyi kapalı tutun.

```sh
./ops/verify-failover.sh
```

Betik her çalışmada rastgele proje adı ile geçici yönetici ve replikasyon parolaları üretir. Docker yöneticisinin ortamı okuyabildiğini varsayın. Ayrı iç ağ kullanılır, ana makineye port yayımlanmaz. Kopyalama hesabına LOGIN ve REPLICATION verilir. Test kurulumunu ve gözlemleri yerel postgres kimliği yapar. Prova sonunda yalnız test projesinin konteynerleri, ağı ve diskleri kaldırılır. Kesinti halinde proje adıyla kalan nesneleri doğrulayın. Çıktıdaki üç PASS satırını ve sıfır çıkış kodunu birlikte arayın.

## Kabul ve hata müdahalesi

1. Flyway ile V25 dahil tüm geçişler uygulanarak boş test veritabanı kurulur. pg_basebackup ile fiziksel kopya alınır. Tek senkron alıcı streaming ve sync durumlarına ulaşmalıdır.
2. Tek remote_apply işleminde 60 tutar, 1 ücret, UNKNOWN durumu, DISPATCH denetim satırı, ham gelen olay ve bekleyen platform.all kaydı oluşturulur. Kopyada tam bir eşleşme beklenir. Veriler yalnız işaretleyicidir. Java komut imzası veya Vault olayı olarak kullanılamaz.
3. Eski yazıcı durdurulur ve exited olduğu doğrulanır. Kanıt yoksa yükseltme yapılmaz. Ardından kopya yazıcı yapılır, aynı işaretler tekrar okunur ve yeni denetim kaydı yazılır. Eski yazıcı kapalı kalmalıdır. Ölçüm durdurma isteğinden son doğrulamaya kadar yerel tam saniyedir. RTO/RPO hedefleri kurumca belirlenmelidir.
4. Senkron kopya kaybı, belirsiz yazıcı durumu, eksik veya mükerrer işaret, başarısız yazma veya sıfırdan farklı çıkışta kabulü durdurun. Kopya beklemesi yazma gecikmesini artırabilir. Otomatik olarak asenkron moda geçmeyin. Prova ortamında eski diski yeniden açmak yerine geçici kümeyi baştan kurun.

## Saha kabulü için kalan kanıt

Kurum veritabanı sorumlusu bağımsız makinelerde yazıcı erişimini kesebilen bir mekanizma, çoğunluk kararı, WAL saklama ve yeniden katılım planı sağlamalıdır. Eski yazıcıyı doğrudan açmak iki ayrı geçmiş oluşturabilir. Yeni birincilden güncellenmiş bir kopya hazırlanmalı ve senkron durumu doğrulanmalıdır. Uygulama ekibi yeniden bağlantıyı, UNKNOWN durumlarının yalnız durum sorgusuyla kapanmasını ve bekleyen olayların tüketicide tekilleştirilmesini ölçmelidir. Gerçek tatbikat için onaylı süreler, yük hedefi, bağlantı kesintisi ve tam saha kaybı senaryoları gereklidir.
