# Firma dondurmasını kaldırma

1. Risk sorumlusu dondurma sebebinin giderildiğini, açık işlemleri ve yetki kayıtlarını doğrular. Dondurulan firmada `POST /v1/unfreeze-requests` isteğine `{}` gönderir. Firma başına tek bekleyen talep vardır.
2. Risk sorumlusu ve onaycılar `GET /v1/unfreeze-requests/{id}` ile talebi okur. Yanıt alanları id, state, digest, created, expires_at, requester ve approvals. Süreler Unix saniyesidir. Talep 900 saniye geçerlidir.
3. Talep sahibinden ve birbirinden farklı iki checker, ayrı ayrı `POST /v1/unfreeze-requests/{id}/decisions` çağrısı yapar. Gövde `{"digest":"<talep özeti>","decision":"approve"}`. Ret için reject kullanılır. Karar tokenı transferle aynı MFA kurallarına tabidir. Her çağrıda Bearer token, her POST için ayrıca geçerli X-Signature ve ayrı Idempotency-Key gerekir.
4. İkinci onayda risk sorumlusunun ve iki onaycının üyelikleri DispatchAuthority ile yeniden doğrulanır. Yetki hizmeti yoksa işlem uygulanmaz. Başarılı uygulamada durum APPLIED olur. Yeni bir freeze, önceki PENDING talebi INVALIDATED yapar. REJECTED veya EXPIRED talep firmayı dondurulmuş bırakır.

Idempotency tekrarı ilk yanıtı döndürür. Güncel durum için GET kullanın. APPLIED yalnız o talebin uygulandığını gösterir. Daha sonra farklı bir dondurma uygulanmış olabilir. Bu akış transferleri yeniden göndermez. Bekleyen ve gönderime uygun işlemler dondurma kaldırılınca tekrar değerlendirilebilir.
