# İç transfer giriş kanıtı ve V26

PostgreSQL için V26, hatalı biçimdeki giriş kanıtlarını, komutun kendisine ait özetleri ve hedefin o gün için bilinen muhasebe veya sağlayıcı kapanış özetlerini reddeder. SHA-256 özeti küçük harfli 64 onaltılık karakter olmalıdır. Biçim kontrolü belgenin gerçekliğini kanıtlamaz. H2 yalnızca biçimi ve komut özeti eşitsizliğini denetler.

## Geçiş

1. Gönderimleri, toplayıcıları ve tüm eski uygulama örneklerini durdurun. V25 yedeğini izole bir kümede geri yükleyip doğrulayın. Önce aşağıdaki ilk sorgunun sonucunu kaydedin. Aynı kopyada Flyway V26 süresini ölçün. Veri hacmi, kilit süresi ve bakım penceresi bilinmiyorsa canlı geçiş yapmayın.
2. V26 tek işlemde rebalance_credit üzerinde ACCESS EXCLUSIVE, book_result, book_close, provider_close ve operation üzerinde SHARE kilitlerini NOWAIT ile ister. Çakışma varsa işlem iptal edilir. Tüm satırları inceleyebileceği için büyük hacimde önceden süre ölçün. Geçiş içinde değişiklik engeli yalnızca kilit altında geçici kaldırılır. Kaynak veya hedef o gün MATCH ise satır yerinde kalır.
3. Yeni kayıt almadan aşağıdaki sayımları karşılaştırın. Etkin ve arşiv toplamı ilk sayıya eşit olmalı ve kesişim boş olmalı. Arşivdeki her satır için olay kaydı açın. Önceden mühürlü hataları kurum incelemesine iletin. Mühürlü geçmişi değiştirmeyin.

```sql
SELECT count(*) FROM rebalance_credit;
SELECT count(*) FROM rebalance_credit_quarantine;
SELECT count(*) FROM rebalance_credit JOIN rebalance_credit_quarantine USING (operation_id);
SELECT reason, archived_at, archived_by, count(*) FROM rebalance_credit_quarantine GROUP BY 1,2,3;
SELECT tgname,tgenabled FROM pg_trigger
 WHERE tgrelid IN ('rebalance_credit'::regclass,'rebalance_credit_quarantine'::regclass)
 AND NOT tgisinternal;
```

## Düzeltme

Arşive uygulama veya toplayıcı yazma yetkisi vermeyin. Yetkili muhasebe toplayıcısı hedef için book_close ve provider_close tablolarını okuyabilmelidir. Bağımsız belgenin imzasını, firmayı, ağı, hedefi, işlem kimliğini, tutarı ve UTC gününü doğrulayın. [Kapanış prosedürünü](books.md) izleyin. Arşivlenen satır için aynı işlem kimliğiyle normal rebalance_credit INSERT yolunu kullanın. Orijinal kanıt arşivde kalır. Yeni kanıtta SQLSTATE 23514 alınırsa belgeyi yeniden inceleyin. UPDATE, DELETE veya tetikleyici kapatma yoluyla düzeltme yapmayın. Her iki cüzdanın aynı gün MATCH olduğunu doğrulamadan gönderimi açmayın.

Geçerli biçimdeki ancak içeriği yanlış bir belge veya sonradan gelen kapanışla çakışan özet otomatik olarak değiştirilemez. Bu durumda mutabakatı kapalı tutun ve ayrı bir inceleme başlatın.

## Geri dönüş

Flyway işlemi başarısız olursa PostgreSQL geri alır. İlk sayımı ve V25 prevent_change tetikleyicisini doğrulayın. Commit sonrası ve yazmalar açılmadan önce sorun çıkarsa önceki doğrulanmış V25 kopyasına kapalı modda dönün. Yeni yazmalar başladıktan sonra eski yedeğe doğrudan dönmeyin. Güncel kayıtları koruyup izole kümede kurtarma ve yeniden mutabakat yapın. Aynı kümeye eski ve yeni sürümü birlikte bağlamayın.
