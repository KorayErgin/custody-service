# Saklama Merkezi

React 19, Recharts, Lucide, yerel Inter yazı tipi ve esbuild kullanılır. Node 22 ve npm ile bu dizinde çalıştırın.

```sh
npm ci --ignore-scripts --no-fund --no-audit
npm test
npm run build
```

Kurum ağı dışarıya kapalıysa bağımlılıkları kurum paket deposundan veya kilit dosyasıyla eşleşen çevrimdışı önbellekten sağlayın. BFF yalnız dist dizinini sunar. Tarayıcıda CDN, imza anahtarı veya doğrudan backend bağlantısı yoktur. Depo kökündeki demo.sh yerel derlemeyi de yapar. Üretim için dist içeriğini paketleyin.

src/console.jsx menüyü, hızlı aramayı, onayları ve genel bakışı yönetir. src/records.jsx filtreleme, sayfalama ve operasyon tablolarını sağlar. app.js veri tazeliği, oturum, BFF ve işlem kurallarını korur. Yönetim ekranlarının bir bölümü ve form diyalogları mevcut HTML şablonlarını kullanır. Bu şablonlarda dinamik değerlerin kaçışını koruyun.
