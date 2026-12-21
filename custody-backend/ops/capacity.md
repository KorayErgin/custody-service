# Rezervasyon kapasitesi için yerel kabul

Java 21, Maven çevrimdışı önbelleği, Docker Compose ve önceden indirilmiş postgres:16-alpine gerekir. Yalnız izole test makinesinde çalıştırın. 127.0.0.1 üzerindeki 35432 portu boş olmalı. Başka testle paralel başlatmayın.

```sh
./ops/verify-capacity.sh
```

Betik tek kullanımlık boş PostgreSQL kümesi oluşturur. Test JVM belleği 640 MiB ile sınırlıdır. Her turda yeni 16 sentetik firma ve cüzdan oluşturulur. Her firmada bir aktör bulunur. Simüle Vault, sabit saat, profil ve günlük mutabakat açıktır. Önceki tur verileri başka firmalarda kalır.

Sekiz istemci dörder cüzdanda ikişerli yarışır. Her cüzdanda ortak bir anahtar iki kez gönderilir. İki istemci ayrıca altışar farklı anahtarla 9 birim transfer ve 1 birim ücret talep eder. 100 birimlik bakiye için yalnızca 10 benzersiz rezervasyon yapılmalıdır. Tur başına 224 çağrı, 160 kayıt, 16 tekrar ve beklenen 48 bakiye reddi gerekir. Yanlış ret, eksik kayıt, mükerrer kayıt veya fazla rezervasyon testi durdurur.

İlk tur ısınma içindir. Takip eden üç turun her birinde yerel geçici kabul eşikleri p95 en fazla 500 ms, p99 en fazla 1000 ms, saniyede en az 20 çağrı ve örneklenen yığın kullanımı en fazla 512 MiB olarak seçildi. Kurumun hizmet hedefleri bilinmiyor. Toplam işlem hızı tekrar ve beklenen reddi içerir. Ölçüm, ilk istemci serbest bırakıldığında başlayıp son yanıtla biter. Yüzdelikler Ledger.write çağrılarının sürelerinden en yakın üst sıra yöntemiyle hesaplanır. Yığın kullanımı her istek sonundaki JVM örneğidir. İşletim sistemi, PostgreSQL ve örnekler arasındaki tepe bellek dahil değildir.

Başarılı çıkıştan sonra PASS capacity satırlarında üç ölçüm ve p95 medyanı ile en yüksek ve düşük p95 farkı bulunur. target/capacity-0.csv ısınmayı, target/capacity-1.csv ile target/capacity-3.csv arasındaki dosyalar ham ölçümleri içerir. Yeniden çalıştırmadan önce sonuçları ayırın. Sürüm karşılaştırması için aynı donanım, JDK, veritabanı imajı, test dosyaları ve veri hacmiyle her sürüm için yeni küme açın. Medyan p95 farkı tur içi değişkenlikten küçükse hızlanma iddiasında bulunmayın.

Bu kapalı çevrim ölçümünde yavaşlayan istekler geliş hızını azaltır. Doygunluk kapasitesi, uzun süreli bellek eğilimi, gerçek kurum gecikmesi veya tek yoğun firma sınırı belirlenemez. HTTP, imza, gerçek Vault, gönderim ve Kafka süreleri ölçülmez. Sonraki deneyde izole laboratuvarda sabit geliş hızıyla tek firma yoğunluğunu artırın. Hata veya bütçe ihlalinde yükü durdurun.
