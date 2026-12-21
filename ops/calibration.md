# Davranış kurallarını çevrimdışı ölçme

Java 21 ve yerel Maven önbelleği gerekir. Backend kökünde aşağıdaki komut yalnız sentetik örneklerle çalışır. Betik ortamdan gelen girdi yolunu temizler. Ağ, gerçek veritabanı ve uygulama başlatılmaz.

```sh
./ops/verify-calibration.sh
```

H2 belleğinde her örnek ayrı bir işlemde değerlendirilir ve geri alınır. Saat 21 Aralık 2026 12.00 UTC olarak sabittir. Ölçüm, talep anındaki gerçek BehaviorRisk.check metodunu ve risk-v2 kurallarını kullanır. Profilde aktör sınırı 5, parçalama adedi 3, medyan çarpanı 5, MAD çarpanı 3, asgari geçmiş 9 ve hedef kontrolü kapalıdır. Araç üretim profilini değiştirmez.

## Anonim girdi

Yalnız yetkili kurum ortamında ve depo dışında saklanan UTF-8 dosyayla çalıştırın. Anahtar, adres, kişi, firma, müşteri, işlem kimliği veya ham olay kullanmayın. Atomik tutarlar da hassas olabilir. Sonuçları toplu olarak saklayın. Örnek yol ve iki satır aşağıdadır.

```sh
./ops/verify-calibration.sh /absolute/anonymized.csv
```

```csv
label,network,limit,gross,history
normal,bitcoin,100,30,500:35:0|200:35:1
anomaly,bitcoin,100,31,500:35:0|200:35:1
```

Her satır tek bir adayın karar öncesindeki bağımsız kesitidir. Satırlar birbirine geçmiş sağlamaz. Etiketi kural sonucundan bağımsız belirleyin. En az bir normal ve bir anomaly örneği gerekir. Boşluk, alıntılama veya ek sütun kullanmayın. Üst sınırlar 4 MiB, 10.000 aday ve aday başına 512 geçmiş kaydıdır.

- network alanına bitcoin, dogecoin, ethereum, avalanche-c, solana, litecoin veya cardano yazın.
- limit tek işlem sınırı, gross ücret dahil aday toplamıdır. Tam atomik birimler 2 ile 35 haneli en büyük pozitif sayı arasında olmalıdır. Aday sınırı aşamaz.
- history alanında aynı cüzdanın kesinleşmiş geçmişini en eskiden en yeniye sıralayın. Dikey çizgiyle ayrılan her kayıt yaş, ücret dahil tutar ve aktör eşleşmesi alanlarından oluşur. Örneğin `500:35:0` 500 saniye önceki 35 birimlik başka aktör işlemidir. Son alan aynı aktör için 1 olur. Geçmiş yoksa son virgülden sonra alanı boş bırakın. Yaş saniye olarak 1–2592001 arasındadır. Oluşturma ve gönderim aynı an kabul edilir. Eşit saniyelerde son satır daha yenidir.

## Sonuçların yorumu

TP doğru ret, TN doğru kabul, FP yanlış ret ve FN kaçırmadır. FPR ve TNR normal etiketlilerin, FNR ve TPR anomali etiketlilerin içindeki paylardır. 0–1 aralığında raporlanır. Sentetik örnekler altı farklı engelleme kuralını ve oran hesaplarını sınar. Aynı tutar sıçraması bir örnekte meşru kabul edilmiştir. Geçmişsiz bir anomalinin kaçması da özellikle beklenir. PASS yalnız test beklentisinin doğrulandığını gösterir.

Dış girdide MEASURE satırı üretilir. Kurumun kabul eşikleri bilinmediğinden otomatik uygunluk kararı yoktur. Ağ ve müşteri segmentlerini ayrı çalıştırın. Eşik belirleme döneminden sonraki bağımsız dönemi doğrulamada kullanın. Bu araç cüzdanlar arası etkinlikleri, bekleyen işlemleri, adres korumasını, yeniden gönderimi ve uçtan uca transfer sürecini modellemez.

## Yedi ağda geçmiş sınırı

Sentetik modda ilk 10 kesitin sonuçları ayrı korunur. Buna ek olarak yedi ağın her biri için dört blokta toplam 24 bağımsız kesit işlenir. Toplam 178 kararın tamamı aynı BehaviorRisk.check kodundan geçer. Ağ sırası sabittir. Her ağın Java Random tohumu, 20261221 tabanına ağ adının Java hashCode değerinin eklenmesiyle elde edilir. Tohum normal tutarı, geçmiş zamanlarını ve aktör eşleşmelerini değiştirir. Testteki ağlara eşit sayıda ve benzer yapıda örnek verilir.

Her blokta önce sekiz geçerli kayda eklenen dokuzuncu örneğin yaşı tam 30 gündür. Bu kayıt pencerenin dışında kalır. Aynı kaydı bir saniye içeri taşımak dokuz geçerli örneği sağlar. Beş medyanı bir atomik birim aşan aynı tutar ilk durumda kabul edilir ve ikinci durumda engellenir. Sabit geçmişte medyanın üç birim üzerindeki normal aday MAD sınırında kabul edilmelidir. Kısa geçmişle dahi beş yakın talep sonrası yeni aktarımı sıklık kuralı engellemelidir.

| Her ağın beklenen sonucu | n | TP | TN | FP | FN |
|---|---:|---:|---:|---:|---:|
| insufficient · 9 kayıttan az | 12 | 4 | 4 | 0 | 4 |
| sufficient · en az 9 kayıt | 12 | 4 | 4 | 4 | 0 |

Bir büyük tutara kasıtlı olarak iki farklı etiket verilir. Bu, tek başına geçmiş tutarlarının işlemin gerekçesini ayıramadığını gösterir. İki grubun vaka bileşimi farklıdır. Grupların FPR ve FNR oranları üretim için tahmin ya da birbirlerine karşı iyileşme ölçüsü olarak kullanılamaz. PASS network satırları beklenen senaryoları raporlar.

Harici CSV modunda sentetik kesitler çalıştırılmaz. Genel MEASURE satırına ek olarak mevcut ağ ve geçmiş grupları için MEASURE network satırları basılır. Paydası bulunmayan grup oranları NA ile gösterilir. Sınıflama yalnız son 30 gün içindeki asgari medyan örneği koşuluna aittir. CUSUM ve seri küçük transfer için ek koşullar [davranış kurallarında](behavior.md) belirtilmiştir.
