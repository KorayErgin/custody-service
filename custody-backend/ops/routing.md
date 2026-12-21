# Platform bazlı olay köprüsü

Köprü açıldığında `custody.bridge.isolated=true` varsayılandır. İzinli `custody.bridge.domains` listesindeki her Vault domaini için işletmeci bir `vault_domain(domain_id,firm,wallet_mode)` satırı, platform başına bir `platform_topic(firm,topic)` satırı sağlamalıdır. Sıcak ve soğuk domainler aynı firmaya aitse tüm olay türleri o firmanın tek topic’ine gider. Kafka anahtarı domain kimliği, değer ise orijinal mesaj baytlarıdır. `custody.bridge.topic` izole modda kullanılmaz. Eski tek domainli mod yalnızca yerel testlerde açıkça seçilebilir.

1. Kafka topic’lerini önceden oluşturun. Her platformun okuma yetkisini kendi topic ve tüketici grubuyla sınırlayın. Yalnızca köprü yazabilsin. Rabbit kuyruğuna yalnızca güvenilir Vault yayıncısı yazabilsin. Domain beyanı tek başına yayıncı kimliğini kanıtlamaz.
2. Geçişte eski köprüyü durdurmadan önce girişi durdurup bekleyen kayıtları tüketin. Eski ortak topic’i yeni platformlara açmayın. Eski `route_firm IS NULL` satırları izole modda yayınlanmaz ve bekliyorsa ilgili domain sırasını bloke eder.
3. Eşlemesi eksik veya geçersiz olaylar `UNROUTABLE_DOMAIN` ile karantinaya alınır. Düzeltilen eşleme için kontrollü yeniden oynatma gerekir. Karantina içeriğini platformlara açmayın.
4. Outbox satırları domain sahipliğini ve topic’i yabancı anahtarlarla sabitler. Eski topic veya domaini başka firmaya devretmeyin. Gönderim öncesinde eşleme ve ham olay kimliği yeniden doğrulanır. Uyuşmazlıkta yayını durdurup inceleyin.
5. Kafka onayı sonrası veritabanı kesintisinde tekrar teslim mümkündür. Tüketiciler `(domainId,id)` ile tekilleştirmelidir.
