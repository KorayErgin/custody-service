'use strict';
const icons={
 home:'M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z',
 wallets:'M19 8V4L5 6Q3 6 3 9V18Q3 20 5 20H21V8H3M21 12H16Q13 14 16 16H21',
 transfers:'M4 7h16l-4-4M20 17H4l4 4',
 balances:'M11 3v10h10A9 9 0 1 1 11 3ZM15 2v7h7Q21 3 15 2Z',
 assets:'M12 2 2 7l10 5 10-5zM2 12l10 5 10-5M2 17l10 5 10-5',
 alerts:'M12 2 3 6v6q0 6 9 10 9-4 9-10V6ZM12 8v5M12 16v.2',
 nodes:'M3 4h18v6H3zM3 14h18v6H3zM6 7h1M6 17h1M16 7h2M16 17h2',
 reconciliations:'M8 5H4v16h16V5h-4M8 3h8v4H8zM8 14l3 3 5-6',
 events:'M4 11a8 8 0 1 1 1 6M1 7l3 5 5-3M12 7v6l3 1',
 next:'m9 6 6 6-6 6',close:'m6 6 12 12M6 18 18 6',menu:'M3 6h18M3 12h18M3 18h18',
 refresh:'M20 9a8 8 0 0 0-14-3L3 9m0-5v5h5M4 15a8 8 0 0 0 14 3l3-3m0 5v-5h-5',
 bell:'M4 17h16l-2-4V9a6 6 0 0 0-12 0v4ZM10 20q2 3 4 0',
 plus:'M5 12h14M12 5v14',company:'M4 21V4l12-2v19M16 9h5v12H2M8 8h1m2 0h1M8 12h1m2 0h1M8 16h1m2 0h1',
 arrow:'M4 12h16m-5-5 5 5-5 5',activity:'M2 12h5l3-9 4 18 3-9h5'
};
const morePages={
 reports:['Vardiya raporu','reconciliations','Son anlık görüntüde devir gerektiren durumlar ve finansal kontroller.'],
 approvals:['Onay merkezi','reconciliations','Ripple onay politikası süreçlerini izleyin ve yerel kontrol taleplerini değerlendirin.'],
 receipts:['Talep takibi','events','Bu sekmede son 24 saat içinde gönderilen talepleri kontrol edin. Oturum değiştiğinde veya sekme kapandığında yerel takip sona erer.'],
 treasury:['Likidite ve ücretler','balances','Güncel bakiyeler ve işlem ücreti gözlemleri'],
 books:['Gün sonu','reconciliations','Defter ve sağlayıcı kapanışlarını karşılaştırın.'],
 cases:['Vaka yönetimi','activity','Bildirimleri üstlenin ve inceleme sonucunu kaydedin.'],
 emergency:['Acil müdahale','alerts','Dondurma yeni gönderimleri durdurur. Başlamış işlemler geri alınamaz.'],
 settings:['Politika ve adresler','assets','Değişiklikler için bağımsız onay gerekir.'],
 platform:['Platform ve erişim','company','Oturumunuzun yetkili olduğu platform ve erişim kapsamı'],
 health:['Sistem sağlığı','activity','Teslimat ve altyapı göstergeleri'],
 bridge:['Olay akışı','transfers','Ripple → RabbitMQ → Yayın kuyruğu → Kafka'],
 history:['Kayıt arama','events','Platform genelinde geçmiş kayıtları sayfa sayfa inceleyin.']
};
for(const [k,[,i]] of Object.entries(morePages))icons[k]=icons[i];
const pages={home:'Genel bakış',wallets:'Cüzdanlar',transfers:'Transferler',balances:'Varlık dengesi',assets:'Varlık yönetimi',alerts:'Anomali merkezi',nodes:'Düğüm durumu',reconciliations:'Mutabakat',events:'Denetim kayıtları'};
const labels={target_wallet:'Hedef cüzdan',id:'İşlem kimliği',kind:'İşlem türü',asset:'Varlık',network:'Ağ',mode:'Cüzdan türü',state:'Durum',status:'Durum',units_atomic:'Toplam',reserved_atomic:'Rezerve',available_atomic:'Kullanılabilir',amount_atomic:'Tutar',fee_atomic:'Ücret',created:'Oluşturma',wallet:'Kaynak cüzdan',digest:'Özet',destination:'Hedef',action:'Talep',enabled:'Etkin',pending:'Bekleyen talep',observed_at:'Gözlem zamanı',active_wallets:'Aktif cüzdan',stale_wallets:'Eski gözlem',warning:'Uyarı',height:'Düğüm yüksekliği',tip:'Ağ yüksekliği',lag:'Gecikme',blocking:'Kesici',code:'Alarm kodu',reason:'Açıklama',ref:'İlgili kayıt',acked_at:'İnceleme zamanı',actor:'Aktör',ts:'Zaman',action_code:'Olay',seq:'Sıra',dispatched:'Gönderim',retry_at:'Tekrar zamanı'};
const names={NOT_SUBMITTED:'Henüz iletilmedi',MISSING:'Kanıt eksik',MATCH:'Mutabık',STALE:'Güncel değil',REVIEW:'İnceleyin',APPLIED:'Uygulandı',INVESTIGATING:'İncelemede',FALSE_POSITIVE:'Yanlış alarm',ESCALATED:'Üst ekipte',CLOSED:'Kapatıldı',PROCESSING:'İşleniyor',EXECUTING:'Yürütülüyor',EXECUTED:'Yürütüldü',FAILED:'Başarısız',REVIEW_LEDGER:'Defter değişikliği',REVIEW_COMPLIANCE:'Uyum ayarı değişikliği',REVIEW_POLICY:'Politika değişikliği',REVIEW_TRUST:'Güven ayarı değişikliği',REVIEW_QUARANTINE:'Karantina incelemesi',QUARANTINE:'Karantinadaki olay',ARCHIVE_DELAY:'Arşiv gecikmesi',RETENTION_DELAY:'Saklama teyidi gecikmesi',OUTBOX_DELAY:'Yayın gecikmesi',UNFROZEN:'Dondurma kaldırıldı',ANOMALY_CONFIG:'Risk ayarı eksik',ANOMALY_PROFILE_CHANGED:'Risk profili değişti',ANOMALY_NO_DESTINATION_HISTORY:'Hedef geçmişi yok',DENIED:'Erişim reddedildi',INTENT_ACCEPTED:'Varlık talebi alındı',RECONCILE_REQUESTED:'Durum sorgusu',ALERT_ACK:'Alarm incelendi',ACTIVE:'Aktif',SETTLED:'Tamamlandı',PENDING:'Beklemede',READY:'Ripple iletim sırası',UNKNOWN:'Belirsiz',REJECTED:'Reddedildi',EXPIRED:'Süresi doldu',ACCEPTED:'İlk talep alındı',SYNCED:'Senkron',NODE_LAG_WARNING:'Hafif gecikme',NODE_STALE:'Eski veri',NODE_UNSYNCED:'Senkron değil',NODE_MISSING:'Veri eksik',NODE_INVALID:'Geçersiz veri',BALANCE_STALE:'Eski bakiye',ADD:'Ekleme',REMOVE:'Çıkarma',ANOMALY:'Anomali',UNKNOWN_TIMEOUT:'Yanıt bekleniyor',BOOK_BREAK:'Mutabakat farkı',FROZEN:'Donduruldu',HELD:'Bekletildi',BLOCKED:'Engellendi',ANOMALY_AMOUNT:'Sıra dışı tutar',ANOMALY_ACTOR_RATE:'Yoğun işlem sıklığı',ANOMALY_DRIFT:'Davranış değişimi',ANOMALY_SPLIT:'Parçalı transfer',ANOMALY_DEVIATION:'Tutar sapması',ANOMALY_SMALL_SERIES:'Seri küçük işlemler',ANOMALY_DESTINATION:'Hedef değişikliği',OPEN:'Açık',ACK:'İncelendi',DISABLED:'Pasif',CREATED:'Oluşturuldu',DISPATCH:'Gönderim',approve:'Onay',reject:'Ret',wallet:'Cüzdan',transfer:'Transfer',asset:'Varlık talebi'};
const $=s=>document.querySelector(s),main=typeof document==='undefined'?null:$('main'),sheet=typeof document==='undefined'?null:$('dialog');
const esc=v=>String(v??'—').replace(/[&<>"']/g,c=>({'&':'&amp;','>':'&gt;','<':'&lt;','"':'&quot;',"'":'&#39;'}[c]));
const icon=k=>'<svg class="ico" aria-hidden="true" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="'+icons[k]+'"/></svg>';
const text=x=>Object.hasOwn(names,x)?names[x]:x;
const network=x=>x==='avalanche-c'?'Avalanche C':x?x.charAt(0).toUpperCase()+x.slice(1):'—';
const mode=x=>x==='hot'?'Sıcak':x==='cold'?'Soğuk':'—';
const short=x=>x?.length>15?x.slice(0,7)+'…'+x.slice(-5):x??'—';
const date=x=>x?new Date(x*1000).toLocaleString('tr-TR',{day:'2-digit',month:'short',hour:'2-digit',minute:'2-digit'}):'—';
const badge=(x,c)=>'<span class="badge '+(c||(['SETTLED','ACTIVE','SYNCED','ACK','ACCEPTED'].includes(x)?'teal':['REJECTED','OPEN','NODE_UNSYNCED','NODE_INVALID','FROZEN','BLOCKED'].includes(x)?'red':'amber'))+'">'+esc(Object.hasOwn(names,x)||!(/^[A-Z_]+$/.test(x))?text(x):'Bilinmeyen durum')+'</span>';
const empty=(s='Kayıt bulunamadı')=>'<div class="empty">'+esc(s)+'</div>';
const button=(x,action,c='')=>'<button class="'+c+'" data-action="'+action+'">'+x+'</button>';
let data,page='home',period=7,stale=false,busy=false,revision=0,selected,posting=false,toastTimer;
function amount(v,row){
 if(v==null||!/^\d+$/.test(String(v)))return '—';
 const d=data.networks.find(x=>x.network===row.network)?.decimals;
 if(!Number.isInteger(d)||d<0||d>36)return String(v)+' atomik birim';
 const s=String(v).padStart(d+1,'0'),frac=d?s.slice(-d).replace(/0+$/,''):'';
 return BigInt(d?s.slice(0,-d):s).toLocaleString('tr-TR')+(frac?','+frac:'');
}
const symbols={BTC:['#f59a21','₿'],ETH:['#6579dc','♦'],SOL:['#162039','≋'],DOGE:['#b79742','Ð'],LTC:['#5374c2','Ł'],ADA:['#306ed2','✳'],AVAX:['#e34351','▲']};
function token(r){
 const a=r.asset||data.networks.find(n=>n.network===r.network)?.asset||'—';
 const [c,s]=Object.hasOwn(symbols,a)?symbols[a]:['#004587',a[0]];
 return '<div class="row"><span aria-hidden="true" class="coin" style="background:'+c+'">'+esc(s)+'</span><div><b>'+esc(a)+'</b><small>'+esc(network(r.network))+'</small></div></div>';
}
const sections={home:'Operasyonlar',balances:'Hazine ve finans',alerts:'Risk ve kontrol',nodes:'Sistem izleme',platform:'Yönetim ve kayıtlar'};
const pageOrder='home approvals receipts wallets transfers balances treasury assets reconciliations books alerts cases emergency settings nodes health bridge platform events history reports'.split(' ');
for(const [k,[v]] of Object.entries(morePages))pages[k]=v;
let desk, platformCode='', receipts=[], archive={kind:'transfers',q:'',index:0}, historyRevision=0;
const currentHeaders=()=>({
 ...(platformCode?{'X-Demo-Platform':platformCode}:{}),
 ...(data?.platform?{'X-Expected-Platform':data.platform}:{})
});
async function readApi(path,headers=currentHeaders()){
 const response=await fetch('/bff/operations/'+path,{headers,cache:'no-store',signal:AbortSignal.timeout(15000)});
 if(!response.ok)throw Error(String(response.status));
 return response.json();
}

const anomaly=r=>r.code==='ANOMALY'||String(r.reason).startsWith('ANOMALY_');
const link=k=>'<a href="#'+k+'" class="link">Tümü '+icon('arrow')+'</a>';
function options(map,selected){return Object.entries(map).map(([k,v])=>'<option value="'+esc(k)+'" '+(selected===k?'selected':'')+'>'+esc(v)+'</option>').join('')}
function filters(){
 const opts={alerts:{open:'Açık',ack:'İncelendi',anomaly:'Anomali',other:'Operasyon'},assets:{enabled:'Etkin',disabled:'Pasif'},nodes:{blocked:'Kesici',ok:'Kesici olmayan'},transfers:Object.fromEntries([...new Set(data.transfers.map(t=>t.state))].map(s=>[s,text(s)])),wallets:{},balances:{}};
 const choices=opts[page];
 if(choices&&['wallets','balances','assets','transfers'].includes(page))Object.assign(choices,{cold:'Soğuk',hot:'Sıcak'});
 return choices;
}
function riskSummary(){
 const all=data.alerts, risk=all.filter(anomaly), open=risk.filter(x=>!x.acked_at);
 return '<section class="panel substats" aria-label="Anomali özeti">'+
  [['Anomali',risk.length],['Açık anomali',open.length],['İncelendi',risk.length-open.length],['Operasyon alarmı',all.length-risk.length]]
  .map(([k,n])=>'<div><small>'+k+'</small><b>'+n+'</b></div>').join('')+'</section>';
}
function distribution(net){
 const groups=data.networks.filter(x=>!net||net===x.network).map(n=>{
  const group=data.balances.filter(x=>x.network===n.network&&x.asset===n.asset);
  const cold=group.find(x=>x.mode==='cold'),hot=group.find(x=>x.mode==='hot');
  if(!group.length)return '';
  const sum=group.some(x=>x.units_atomic==null)?null:group.reduce((acc,x)=>acc+BigInt(x.units_atomic),0n);
  const pct=sum?Number(BigInt(cold?.units_atomic||'0')*10000n/sum)/100:null;
  return '<article>'+token(n)+(pct===null?'<small>'+ (sum===null?'Gözlem eksik':'Bakiye yok')+'</small>':'<div class="ratio"><i style="width:'+pct+'%"></i></div><div class="row"><small>Soğuk %'+pct.toLocaleString('tr')+'</small><small class="push">Sıcak %'+(100-pct).toLocaleString('tr')+'</small></div>')+'</article>';
 });
 return '<div class="distribution">'+groups.join('')+'</div>';
}
function windowNote(){
 const caps={wallets:500,transfers:500,assets:500,alerts:300,events:200,reconciliations:200};
 if(page==='approvals'&&(desk?.approvals?.length>=100||desk?.changes?.length>=500||desk?.policyReceipts?.length>=200))return '<p class="notice amber">Onay listesi sınırlı olabilir. Geçmiş kayıtları ayrıca kontrol edin.</p>';
 const limited=Object.keys(caps).filter(k=>(k===page||page==='home')&&data[k].length>=caps[k]);
 return limited.length?'<p class="notice amber">Görünüm kayıt sınırına ulaştı. Özet ve arama yalnızca yüklenen kayıtları içerir.</p>':'';
}
const descriptions={home:'Cüzdan, transfer ve risk durumunun özeti',wallets:'Sıcak ve soğuk cüzdanların son bakiyeleri',transfers:'Gönderimler, onay durumları ve işlem ücretleri',balances:'Ağ ve cüzdan türü bazında son doğrulanmış tutarlar',assets:'Varlık ekleme veya çıkarma talebi için ilgili kaydı seçin.',alerts:'Anomali bildirimlerini ve operasyon alarmlarını inceleyin.',nodes:'Ağ yüksekliğini ve senkronizasyon gecikmesini izleyin.',events:'Platformunuza ait denetim geçmişi',reconciliations:'Sonucu belirsiz işlemlerde yalnızca durum sorgulanır.'};
for(const [k,[,,desc]] of Object.entries(morePages))descriptions[k]=desc;
function render(){
 const makerOnly=data?.role==='maker'&&!data.demo;
 const moveOnly=makerOnly&&page==='balances';
 const title=moveOnly?'Cüzdan dengeleme':pages[page];
 const desc=moveOnly?'İzinli rotalar arasından kaynak ve hedef seçin.':makerOnly&&page==='wallets'?'Cüzdanları inceleyin veya oluşturma talebi gönderin.':descriptions[page];
 document.title=pages[page]+' · Saklama Operasyonları';
 const records=data&&!moveOnly&&page!=='home'&&!Object.hasOwn(morePages,page);
 const content=!data||page==='home'?'':moveOnly?grid('İzinli rotalar',data.routes,null,!busy&&!stale?button('Dengeleme talebi','rebalance','primary'):''):
  records?(page==='alerts'?riskSummary():'')+tableActions():workspace();
 return window.mountConsole({page,title,desc,data,desk,platformCode,busy,stale,content,pages,sections,
   translated,records,filters:records?filters():null,distribution,canCreate:hasRole('maker'),allowed:allowedPages(),banner:data?deskBanner()+windowNote():'',amount,network,text,mode,date,anomaly,
   symbols,period,changePeriod:value=>{period=value;render()}});

}
function rebalance(net="",filter=""){
 if(!data||busy||stale||!snapshotCurrent())return;
 const routes=(data.routes||[]).filter(r=>(!net||net===r.network)&&(!filter||filter===r.mode)
   &&(data.role==='maker'&&!data.demo||data.wallets.some(w=>w.id===r.wallet&&w.available_atomic!=null&&BigInt(w.available_atomic)>0n)
   &&data.nodes.some(n=>n.network===r.network&&!n.blocking)));
 const titles=routes.map(r=>network(r.network)+' · '+mode(r.mode)+' → '+mode(r.target_mode)+' · '+short(r.wallet));
 sheet.innerHTML='<div class="heading"><h2 id="dialog-title">Dengeleme talebi</h2>'+button('Kapat','cancel')+'</div><div class="body moveBox">'+
   (routes.length?'<label>Kaynak ve yön<select id="direction">'+options(titles,'0')+'</select></label><div id="routeInfo"></div>'+
    '<label>Gönderilecek tutar<input id="moveAmount" inputmode="decimal" maxlength="40" placeholder="0,00" autocomplete="off"></label>'+
    '<p class="notice blue">Ağ ücreti ayrıca rezerve edilir. Transfer kararlarını Ripple onay politikası yönetir.</p>'+
    '<div id="message" role="alert"></div><div class="actions">'+button('Vazgeç','cancel')+button('Talebi incele','reviewMove','primary')+'</div>':
    '<p>Bu filtrede güncel bakiyesi ve etkin rotası olan bir kaynak yok.</p>')+'</div>';
 sheet.showModal();
 if(!routes.length)return;
 const displayRoute=()=>{
   const r=routes[Number($('#direction').value)], w=data.wallets.find(w=>w.id===r.wallet)||{id:r.wallet,network:r.network,mode:r.mode,asset:data.networks.find(n=>n.network===r.network)?.asset};
   selected={k:'moves',route:r,w,key:crypto.randomUUID().replaceAll('-','')};
   $('#routeInfo').innerHTML='<small>Kaynak · '+esc(w.id)+'</small><small>Hedef · '+esc(r.target_wallet)+'</small>'+(w.available_atomic==null?'<p>Bakiye ve düğüm durumu gönderim sırasında denetlenir.</p>':'<p>Kullanılabilir <b>'+esc(amount(w.available_atomic,w))+' '+esc(w.asset)+'</b></p>');
   $('#moveAmount').value='';$('#message').textContent='';
 };
 $('#direction').onchange=displayRoute;
 displayRoute();
}
function reviewMove(){
 const {w,route}=selected, input=$('#moveAmount').value.trim();
 const d=data.networks.find(x=>x.network===w.network).decimals;
 if(!/^[0-9]+([,.][0-9]+)?$/.test(input)||input.split(/[,.]/)[1]?.length>d){
   $('#message').textContent='Binlik ayırıcı kullanmadan en fazla '+d+' ondalık basamak girin.';return;
 }
 const [whole,fraction='']=input.split(/[,.]/), units=BigInt(whole+fraction.padEnd(d,'0'));
 if(units<=0n||w.available_atomic!=null&&units>=BigInt(w.available_atomic)||String(units).length>35){
   $('#message').textContent='Ücret için bakiye bırakacak pozitif bir tutar girin.';return;
 }
 selected.r={wallet:w.id,target_wallet:route.target_wallet,amount_atomic:String(units)};
 $('#direction').disabled=true;$('#moveAmount').disabled=true;
 selected.action=amount(String(units),w)+' '+w.asset+' · '+mode(w.mode)+' → '+mode(route.target_mode)+' dengeleme talebi';
 confirmAction();
}
let fetchedAt=0;
function snapshotCurrent(){
 return data&&Math.max(0,Date.now()-fetchedAt)<30000;
}
function expireView(){
 if(!data||posting)return;
 const elapsed=Math.max(0,Date.now()-fetchedAt)/1000;
 let changed=false;
 for(const r of [...data.wallets,...data.balances]){
  let at=r.observed_at??r.oldest_observed_at;
  if(r.units_atomic!=null&&(at==null||data.observed_at+elapsed-at>30)){
   r.units_atomic=r.available_atomic=null;r.warning='BALANCE_STALE';changed=true;
  }
 }
 if(sheet.open&&(snapshotCurrent()&&$('#policyDetail')||selected?.k==='desk'&&!selected.request&&!$('#policyDetail')))return;
 if(!snapshotCurrent()||changed){
  if(sheet.open){sheet.close();selected=null;toast('Gözlem süresi doldu. Güncel veriyi kontrol edin.');}
  if(!snapshotCurrent())stale=true;
  if(!document.hidden&&!busy&&!stale)load();
  else if(changed||stale)render();
 }
}

function details(id){
 const [k,i]=id.split(':'),r=data[k][i];
 const action=k==='alerts'&&!r.acked_at?'İncelendi olarak işaretle':k==='reconciliations'?'Durum sorgula':k==='assets'&&hasRole('maker')&&!r.pending?r.enabled?'Çıkarma talebi oluştur':'Ekleme talebi oluştur':'';
 selected={k,r,action,key:action&&globalThis.crypto?.randomUUID?.().replaceAll('-','')};
 let content='';
 for(const [field,value] of Object.entries(r)){
  if(!Object.hasOwn(labels,field))continue;
  const val=value==null?'—':typeof value==='boolean'?value?'Evet':'Hayır':field==='mode'?mode(value):field.endsWith('_atomic')?amount(value,r)+' '+r.asset:['observed_at','ts','created','dispatched','retry_at','acked_at'].includes(field)?date(value):translated(field,value);
  content+='<dt>'+labels[field]+'</dt><dd>'+esc(val)+'</dd>';
 }
 const note=k==='alerts'?'İnceleme kaydı alarmın temel nedenini veya işlem engelini kaldırmaz.':k==='assets'?'Onayları Ripple onay politikası yönetir. İlk talebin kabulü varlığın durumunu değiştirmez.':k==='reconciliations'?'İşlem yeniden gönderilmez. Yalnız durum kontrolü istenir.':'';
 sheet.innerHTML='<div class="heading"><h2 id="dialog-title">'+(k==='intents'?'Varlık talebi':pages[k])+'</h2><button class="iconBtn" data-action="cancel" aria-label="Kapat">'+icon('close')+'</button></div><div class="body"><dl>'+content+'</dl>'+(note?'<p class="notice blue">'+note+'</p>':'')+'<div id="message" role="alert"></div><div class="actions">'+button('Kapat','cancel')+(k==='alerts'&&desk?button('Vakayı yönet','case'):'')+(action&&selected.key&&!busy&&!stale?button(action,'confirm','primary'):'')+'</div></div>';
 sheet.showModal();
 if(['wallets','transfers','intents','reconciliations'].includes(k))attachPolicy(r.id);
}
function confirmAction(){
 $('.actions').innerHTML=button('İptal','cancel')+button('Onayla','submit','primary');
 $('#message').textContent=selected.action+' işlemini onaylıyor musunuz?';
 $('[data-action="submit"]').focus();
}
function toast(message){
 clearTimeout(toastTimer);$('#toast').textContent=message;toastTimer=setTimeout(()=>$('#toast').textContent='',5000);
}
async function submit(){
 if(posting||busy||stale||!selected?.key||!snapshotCurrent()){expireView();return;}
 posting=true;
 const {k,r,key}=selected;
 if(receipts.some(r=>!r.found)&&(['moves','assets'].includes(k)||selected.request?.[0]==='wallets')){
  posting=false;$('#message').textContent='Teyit bekleyen kayıtları Talep takibi ekranından kontrol edin.';return
 }
 const [path,body]=selected.request|| (k==='moves'?['operations/rebalances',r]:k==='alerts'?['alerts/'+encodeURIComponent(r.id)+'/ack',{}]:k==='reconciliations'?['reconciliations/'+encodeURIComponent(r.id),{digest:r.digest}]:['operations/asset-intents',{asset:r.asset,network:r.network,mode:r.mode,action:r.enabled?'REMOVE':'ADD'}]);
 sheet.querySelectorAll('button').forEach(b=>b.disabled=true);
 $('#message').textContent='İşlem gönderiliyor…';
 try{
  remember(key);
  const headers={...currentHeaders()};
  if(data.demo&&selected.checker)headers['X-Demo-Checker']=selected.checker;
  const response=await fetch('/bff/'+path,{method:'POST',headers:{...headers,'Content-Type':'application/json','Idempotency-Key':key},body:JSON.stringify(body),signal:AbortSignal.timeout(15000)});
  if(!response.ok){
   const e=await response.json();
   if(response.status>=400&&response.status<500&&response.status!==408&&e.error!=='BFF_RESULT_UNKNOWN')forget(key);
   throw new Error(e.error||'UNKNOWN');
  }
  markDone(key);sheet.close();toast(['moves','assets'].includes(k)?'İletim sırasına alındı.':'Talebiniz alındı.');
 }catch(err){
  $('#message').textContent='İşlem teyit edilemedi. Tekrar göndermeden önce durumunu kontrol edin. '+(/^[A-Z_]+$/.test(err.message)?Object.hasOwn(names,err.message)?text(err.message):'':'');
  $('.actions').innerHTML=button('Kapat','cancel');
 }finally{
  posting=false;sheet.querySelectorAll('button').forEach(b=>b.disabled=false);await load();
 }
}
function sameSession(overview,detail){
 return Boolean(overview.platform&&overview.session_scope&&(!detail||
   detail.platform===overview.platform&&detail.role===overview.role&&detail.session_scope===overview.session_scope));
}
async function load(){
 const n=++revision,requestedAt=Date.now();
 busy=true;render();
 try{
  const [fresh,more]=await Promise.all([readApi('overview'),readApi('desk').catch(()=>null)]);
  if(n!==revision)return;
  if(!['risk','maker','checker'].includes(fresh.role)||!fresh.session_scope)throw Error('SESSION');
  for(const name of ['networks','wallets','transfers','balances','assets','intents','alerts','events','nodes','reconciliations']){
   if(!fresh.demo&&fresh.role!=='risk'&&fresh[name]===undefined)fresh[name]=[];
   if(!Array.isArray(fresh[name]))throw new Error('schema');
  }
  if(!sameSession(fresh,more))throw Error('SESSION');
  if(fresh.demo&&!platformCode)platformCode='atlas';
  if(data&&(fresh.platform!==data.platform||fresh.session_scope!==data.session_scope||fresh.role!==data.role)){historyRevision++;receipts=[];archive={kind:'transfers',q:'',index:0};if(sheet.open)sheet.close();selected=null;}
  data=fresh;desk=more;if(!allowedPages().includes(page))page=allowedPages()[0];fetchedAt=requestedAt;stale=false;
  await refreshReceipts(n);
 }catch(e){
  if(n!==revision)return;
  stale=true;historyRevision++;desk=null;receipts=[];archive={kind:'transfers',q:'',index:0};
  if(sheet.open)sheet.close();selected=null;data=null;
 }finally{
  if(n===revision){busy=false;render()}
 }
}
function menu(open){
 $('#side').classList.toggle('open',open);$('#scrim').hidden=!open;$('#workspace').inert=open;
 if(open)$('nav [aria-current]')?.focus();
}
function route(){
 const hash=location.hash.slice(1);
 if(hash==='main'){main.focus();return}
 page=allowedPages().includes(hash)?hash:allowedPages()[0];menu(false);if(sheet.open&&!posting)sheet.close();render();main.focus();scrollTo(0,0);
}
Object.assign(labels,{review:'Değerlendirme',hot_atomic:'Sıcak (atomik)',cold_atomic:'Soğuk (atomik)',hot_available_atomic:'Sıcak serbest (atomik)',cold_available_atomic:'Soğuk serbest (atomik)',settled_24h_atomic:'24 sa. çıkış (atomik)',quoted_24h_atomic:'24 sa. ücret (atomik)',actor_max:'Aktör sınırı',split_count:'Bölünme eşiği',median_multiple:'Medyan çarpanı',mad_multiple:'MAD çarpanı',min_samples:'Minimum örnek',protect_destination:'Hedef kontrolü',request_id:'Ripple talebi',authority:'Onay yönetimi',intent_asset:'Talep varlığı',role_name:'Rol',active_until:'Geçerlilik',single_atomic:'Tek işlem (atomik)',daily_atomic:'Günlük (atomik)',per_minute:'Dakikada',revision:'Sürüm',alias:'Hedef adı',source_wallet:'Kaynak',expected_atomic:'Beklenen (atomik)',actual_atomic:'Gerçek (atomik)',difference_atomic:'Fark (atomik)',checked_at:'Kontrol',business_day:'İş günü',quoted_atomic:'Teklif (atomik)',settlement_version:'Kesinleşme sürümü',recorded_at:'Kayıt',entity_kind:'Nesne türü',entity_id:'Nesne',event_id:'Olay kimliği',received_ms:'Alındı (ms)',sent_ms:'İletildi (ms)',attempts:'Deneme',component:'Bileşen',count:'Adet'});
Object.assign(names,{EXECUTING:'Uygulanıyor',EXECUTED:'Uygulandı',FAILED:'Başarısız',PROCESSING:'İşleniyor',APPROVED:'Onaylandı',NOT_SUBMITTED:'İletilmedi',SKIPPED:'Atlandı',CLOSED:'Kapandı',ESCALATED:'Üst ekibe iletildi',INVESTIGATING:'İncelemede',FALSE_POSITIVE:'Yanlış alarm',change:'Kontrol değişikliği',unfreeze:'Dondurma kaldırma'});
Object.assign(labels,{component:'Bileşen',metric:'Ölçüm',reading:'Değer',unit:'Birim',business_day:'Gün (UTC)',chain_atomic:'Zincir',platform_atomic:'Platform',actual_atomic:'Gerçekleşen',expected_atomic:'Beklenen',difference_atomic:'Fark',comparison:'Dört kaynak',tx_hash:'Zincir işlem kimliği',block_height:'Blok',confirmations:'Teyit',finality:'Kesinleşme',target_percent:'Sıcak hedef (%)',suggested_atomic:'Öneri (atomik)',direction:'Yön',decision:'Karar',summary:'İçerik',maker:'Talep sahibi',approvals:'Yerel onay',expires_at:'Geçerlilik',scope:'Kapsam',target:'Hedef',value:'Değer',note:'Not',owner:'Sorumlu',updated:'Güncelleme',found:'Sorgu',key:'Talep anahtarı',route:'İşlem yolu'});
Object.assign(labels,{base:'Temel sürüm',target_mode:'Hedef türü',oldest_observed_at:'En eski gözlem',current:'Güncel',next_day:'Sonraki gün',role:'Rol',day:'Gün',provider_atomic:'Sağlayıcı bakiyesi',source:'Kaynak'});
Object.assign(names,{
 hot:'Sıcak',cold:'Soğuk',maker:'Talep oluşturan',checker:'Onaycı',risk:'Risk sorumlusu',reader:'Görüntüleyici',admin:'Yönetici',auditor:'Denetçi',
 OK:'Normal',WARNING:'Uyarı',ERROR:'Hata',CRITICAL:'Kritik',CONFIRMED:'Teyit edildi',FINAL:'Kesinleşti',REORG:'Zincir yeniden düzenlendi',NO_SCOPE:'Kapsam tanımlı değil',NO_RESULT:'Sonuç yok',RECORDED:'Kaydedildi',STOP:'Durdurma',STOPPED:'Durduruldu',POLICY_INTENT_RECEIVED:'Ripple talebi alındı',RIPPLE_POLICY:'Ripple politikası',FINAL_REJECTION:'Kesin ret',CONTROL_REQUEST:'Kontrol talebi',CONTROL_APPROVED:'Kontrol onaylandı',CONTROL_REJECTED:'Kontrol reddedildi',CONTROL_APPLIED:'Kontrol uygulandı',CONTROL_EXPIRED:'Kontrol süresi doldu',UNFREEZE_APPROVED:'Kaldırma onaylandı',UNFREEZE_REJECTED:'Kaldırma reddedildi',UNFREEZE_REQUESTED:'Dondurma kaldırma talebi',
 NETWORK:'Ağ',MODE:'Cüzdan türü',WALLET:'Cüzdan',ASSET:'Varlık',WITHDRAWAL:'Tüm çıkışlar',BLOCK_CLIENT:'İstemciyi engelle',RESTORE_CLIENT:'İstemci engelini kaldır',BLOCK:'Engelle',RESTORE:'Engeli kaldır',RELEASE:'Kapsamı aç',RESUME:'Devam et',SINGLE_LIMIT:'İşlem limiti',DAILY_LIMIT:'Günlük limit',MIN_RESERVE:'Asgari rezerv',HOT_TARGET:'Sıcak cüzdan hedefi',DENY_ADDRESS:'Adresi engelle',ALLOW_ADDRESS:'Adres engelini kaldır',
 GAS:'Ağ ücreti',UTXO:'Harcanmamış çıktılar',NONCE:'İşlem sıra numarası',TRANSFER:'Transfer',ORDER:'Emir',INTENT:'Talep',ACCOUNT:'Hesap',TRANSACTION:'Zincir işlemi',ADDRESS:'Adres',TICKER:'Varlık kodu',
 REFRESH_ACCOUNT:'Hesap yenileme',REFRESH_BALANCE:'Bakiye yenileme',AUDIT_CONFIGURATION:'Yapılandırma denetimi',RECONCILE_INTENT:'Talep mutabakatı',RECONCILE_TRANSACTION:'Zincir işlemi mutabakatı',RECONCILE_TRANSFER:'Transfer mutabakatı',
 GenesisSucceeded:'İlk kurulum tamamlandı',QuarantineApplied:'Karantina uygulandı',QuarantineSkipped:'Karantina atlandı',SystemPropertySet:'Sistem özelliği ayarlandı',TrustedPublicKeyAdded:'Güvenilen açık anahtar eklendi',VaultKeyMaterialRewrapCompleted:'Kasa anahtarı yeniden korumaya alındı',VaultKeyMaterialRewrapFailed:'Kasa anahtarının koruması yenilenemedi',
 AMBIGUOUS_HEADERS:'İstek başlıkları çelişiyor',INVALID_KEY:'Talep anahtarı geçersiz',INVALID_LENGTH:'İstek boyutu geçersiz',UNSUPPORTED_ENCODING:'Kodlama desteklenmiyor',JSON_ONLY:'JSON gerekli',INVALID_JSON:'Geçersiz JSON',METHOD_NOT_ALLOWED:'İşleme izin verilmiyor',NOT_ACCEPTABLE:'Yanıt biçimi desteklenmiyor',FIELDS:'Alanları kontrol edin',INVALID_CURSOR:'Sayfa konumu geçersiz',INVALID_MODE:'Cüzdan türü geçersiz',INVALID_TRANSFER:'Geçersiz transfer',DECISION:'Geçersiz karar',NOT_FOUND:'Kayıt bulunamadı',NO_OPEN_ALERT:'Açık alarm bulunamadı',
 TOKEN_REQUIRED:'Oturum açmanız gerekiyor',INVALID_IDENTITY:'Kimlik doğrulanamadı',CERTIFICATE_BINDING:'Sertifika eşleşmedi',UNEXPECTED_CHALLENGE:'Doğrulama isteği beklenmiyor',MFA_REQUIRED:'Ek kimlik doğrulaması gerekiyor',SIGNATURE_REQUIRED:'Dijital imza gerekli',INVALID_SIGNATURE:'İmza geçersiz',SIGNER_MISMATCH:'İmzalayan eşleşmedi',ROLE:'Rolünüz bu işlem için yetkili değil',TENANT:'Platform eşleşmedi',ROLE_REVOKED:'Rol yetkisi kaldırıldı',NETWORK_DISABLED:'Ağ kapalı',HOT_DISABLED:'Sıcak cüzdan işlemleri kapalı',IDENTITY_UNAVAILABLE:'Kimlik hizmetine erişilemiyor',SIGNATURE_VERIFIER_UNAVAILABLE:'İmza denetimi kullanılamıyor',AUDIT_UNAVAILABLE:'Denetim hizmetine erişilemiyor',AUTHORITY_UNAVAILABLE:'Yetki doğrulanamadı',
 RECONCILIATION_OFFLINE:'Mutabakat hizmeti çevrim dışı',RECONCILIATION_COOLDOWN:'Yeni mutabakat sorgusu için bekleyin',VAULT_OFFLINE:'Kasa çevrim dışı',HOT_VAULT_OFFLINE:'Sıcak kasa çevrim dışı',POLICY_UNAVAILABLE:'Politika okunamadı',POLICY_UNVERIFIED:'Politika doğrulanamadı',RIPPLE_DECISION_ONLY:'Kararlar Ripple üzerinden verilir',CLIENT_NOT_ELIGIBLE:'İstemci bu işlem için uygun değil',CLIENT_BLOCKED:'İstemci engelli',SCOPE_STOPPED:'Bu kapsamda işlemler durduruldu',ADDRESS_BLOCKED:'Adres engelli',RESERVE_FLOOR:'Asgari rezerv korunmalı',NOT_FROZEN:'Platform dondurulmamış',REQUEST_EXISTS:'Talep zaten var',KEY_CONFLICT:'Talep anahtarı çakıştı',DUPLICATE_APPROVAL:'Tekrarlı onay',WALLET_UNAVAILABLE:'Cüzdan kullanılamıyor',APPROVALS:'Onay koşulları karşılanmadı',CHECKER:'Onaycı yetkisi gerekli',SELF_APPROVAL:'Kendi talebinizi onaylayamazsınız',MAKER_INACTIVE:'Talep sahibinin yetkisi etkin değil',
 INTEGRITY:'Bütünlük kontrolü başarısız',LIMIT:'Limit aşıldı',VELOCITY:'İşlem sıklığı aşıldı',INSUFFICIENT:'Bakiye yetersiz',RESERVATIONS_EXCEED_BALANCE:'Ayrılan tutar bakiyeyi aşıyor',BALANCE_UNVERIFIED:'Bakiye doğrulanamadı',QUOTE_UNVERIFIED:'Ücret teklifi doğrulanamadı',QUOTE_CHANGED:'Ücret teklifi değişti',POLICY_CHANGED:'Politika değişti',AUDIT_MISSING:'Denetim kaydı eksik',AUDIT_MISMATCH:'Denetim kaydı uyuşmuyor',AUDIT_NOT_ARCHIVED:'Denetim kaydı arşivlenmedi',RETENTION_UNVERIFIED:'Saklama kanıtı doğrulanamadı',UNCONFIRMED:'Teyit edilmedi',UNBOUND_RESULT:'Sonuç taleple eşleştirilemedi',CONFLICTING_EVIDENCE:'Kanıtlar çelişiyor',REJECTION_UNPROVEN:'Ret doğrulanamadı',UNAVAILABLE:'Hizmet kullanılamıyor',
 BOOKS_DISABLED:'Gün sonu kapalı',BOOK_HOLD:'Gün sonu nedeniyle bekletiliyor',BOOK_MATCH:'Gün sonu mutabık',BOOK_VERSION_CONFLICT:'Defter sürümü uyuşmuyor',CUT_CONFLICT:'Kesim sürümleri uyuşmuyor',SCOPE_REQUIRED:'Kapsam gerekli',CLOSE_MISSING:'Kapanış eksik',BAD_EVIDENCE:'Kanıt geçersiz',UNRESOLVED:'Çözüm bekliyor',STALE_CLOSE:'Kapanış güncel değil',DEBIT_MISMATCH:'Çıkış farkı',BALANCE_MISMATCH:'Bakiye farkı',SOURCE_MISSING:'Kaynak eksik',
 SIZE:'Boyut sınırı',DOMAIN:'Alan geçersiz',CROSS_DOMAIN:'Alan uyuşmazlığı',UNROUTABLE_DOMAIN:'Alan yönlendirilemiyor',SEQUENCE:'Sıra hatası',SEQUENCE_CONFLICT:'Sıra çakışması',ID_CONFLICT:'Kimlik çakışması',UNKNOWN_TYPE:'Bilinmeyen tür',MALFORMED_EVENT:'Olay biçimi bozuk',UUID:'Geçersiz kimlik',ARRAY:'Geçersiz liste',ENUM:'Geçersiz seçenek',LEDGER_ID:'Defter kimliği geçersiz',TEXT:'Geçersiz metin',NUMBER:'Geçersiz sayı',SIEM_POLL_FAILED:'SIEM sorgusu başarısız',NO_ACK:'Teyit yok',TIMEOUT:'Süre aşımı',INTERRUPTED:'Kesinti',TRANSPORT:'İletişim hatası',INTERNAL:'Sistem hatası',
 ASSET_NOT_CONFIGURED:'Varlık tanımlı değil',REBALANCE_ROUTE:'Dengeleme rotasını kontrol edin',ASSET_STATE:'Varlık durumu uygun değil',ASSET_IN_USE:'Varlık kullanımda',ASSET_CHANGE_PENDING:'Varlık değişikliği bekliyor',ASSET_CLEARANCE_REQUIRED:'Varlık için uygunluk kontrolü gerekli',ASSET_INTENT_OFFLINE:'Varlık talebi hizmeti çevrim dışı',INTENT_UNCONFIRMED:'Talep teyit edilmedi',INTENT_UNKNOWN:'Talep durumu belirsiz',
 BFF_ACCESS:'Erişim reddedildi',BFF_CLIENT_CREDENTIALS:'İstemci doğrulanamadı',BFF_HOST:'Sunucu doğrulanamadı',BFF_ORIGIN:'İstek kaynağı doğrulanamadı',BFF_PLATFORM_CHANGED:'Platform değişti',BFF_RESULT_UNKNOWN:'İşlem sonucu belirsiz',BFF_SESSION:'Oturumu yenileyin',BFF_UNAVAILABLE:'Bağlantı kurulamadı',BFF_UNCONFIGURED:'Bağlantı yapılandırılmadı',STORAGE_REQUIRED:'Talep kaydı için tarayıcıda oturum depolamasını etkinleştirin'
});
for(const state of ['OPEN','INVESTIGATING','ESCALATED','CLOSED','FALSE_POSITIVE'])names['CASE_'+state]='Vaka · '+names[state];
for(const [entity,label] of Object.entries({Account:'Hesap',Address:'Adres',Backup:'Yedek',Balances:'Bakiyeler',ComplianceConfiguration:'Uyum ayarı',Domain:'Alan',Endpoint:'Uç nokta',Intent:'Talep',Ledger:'Defter',Manifest:'Bildirim dosyası',Policy:'Politika',Ticker:'Varlık kodu',Transaction:'Zincir işlemi',Transfer:'Transfer',TrustedPublicKey:'Güvenilen açık anahtar',User:'Kullanıcı',Vault:'Kasa'})){
 for(const [verb,word] of Object.entries({Updated:'güncellendi',Created:'oluşturuldu',Executed:'uygulandı',Closed:'kapatıldı',Detected:'tespit edildi'}))names[entity+verb]=label+' '+word;
}
names.REBALANCE_UNMATCHED='Dengeleme transferinin hedef alacağı eşleşmedi';
const hasRole=role=>data?.demo===true||data?.role===role;
const rolePages={maker:['wallets','balances','assets','receipts'],checker:['approvals','receipts']};
function allowedPages(){
 if(!data||hasRole('risk'))return pageOrder;
 return rolePages[data.role]||[];
}
function translated(k,v){
 if(v==null)return '—';
 if(typeof v==='boolean')return v?'Evet':'Hayır';
 if(k==='network')return network(v);
 if(['mode','target_mode'].includes(k))return mode(v);
 if(['created','ts','updated','dispatched','retry_at','active_until'].includes(k)||k.endsWith('_at'))return /^\d{10}$/.test(v)?date(v):v;
 if(k==='summary'){
  const parts=String(v).split(' · ');
  if(parts.length>1){
   if(['cold','hot'].includes(parts[1])){
    parts[0]=network(parts[0]);parts[1]=mode(parts[1]);parts[2]=parts[2]?.replace(/^(ADD|REMOVE) /,(_,x)=>text(x)+' ');
   }else{
    parts[0]=text(parts[0]);
    const pair=parts[1].split(' → ');
    if(pair.length===2)parts[1]=translated('target',pair[0])+' → '+translated('value',pair[1]);
   }
  }
  return parts.join(' · ');
 }
 if(k==='route'){
  const [path,...tail]=String(v).split('/');
  const title={alert:'Alarm',case:'Vaka',change:'Kontrol değişikliği',control:'Kontrol kararı',stop:'Durdurma',reconcile:'Mutabakat',decision:'Karar',rebalance:'Dengeleme',freeze:'Dondurma','asset-intent':'Varlık talebi','asset-decision':'Varlık kararı'};
  return [Object.hasOwn(title,path)?title[path]:text(path),...tail.map(x=>x==='books'?'Gün sonu':x)].join(' · ');
 }
 if(k==='target')return v==='all'?'Tüm çıkışlar':String(v).replace(/^(bitcoin|dogecoin|ethereum|solana|cardano|litecoin|avalanche-c)\.(cold|hot)$/,(_,n,x)=>network(n)+' · '+mode(x));
 if(k==='value'&&['BLOCK','RESTORE','RESUME'].includes(v))return text(v);
 if(['kind','state','status','action','role_name','action_code','role','decision','scope','finality','comparison','authority','code','warning','component','reason','entity_kind'].includes(k))return text(v);
 return v;
}

if(typeof document!=='undefined'){
 // Remove only obsolete receipt keys created before session-scoped storage.
 try{
  for(const key of Object.keys(localStorage)){
   if(/^custody\.request\..+\.[a-f0-9]{32}$/.test(key)&&['pending','accepted'].includes(localStorage.getItem(key)))localStorage.removeItem(key);
  }
 }catch{}

 document.addEventListener('submit',e=>{
  if(e.target.id!=='historyForm')return;
  e.preventDefault();const f=new FormData(e.target);
  archive={kind:f.get('kind'),q:f.get('q').trim(),index:0};searchPast(0);
 });
 window.addEventListener('hashchange',route);
 document.addEventListener('click',e=>{
  const el=e.target.closest('[data-action],[data-id],a,#scrim');if(!el)return;
  if(el.closest('#side')||el.id==='scrim')menu(false);
  if(el.dataset.id)details(el.dataset.id);
  if(el.dataset.action?.startsWith('desk-'))deskAction(el.dataset.action.slice(5));
  if(el.dataset.action==='case'){const alert=selected.r;sheet.close();caseForm(alert.id)}
  switch(el.dataset.action){
   case 'print':if(page==='reports'&&snapshotCurrent()&&!stale)window.print();else toast('Görünümü yenileyin.');break;
   case 'rebalance':rebalance(el.dataset.net,el.dataset.filter);break;
   case 'reviewMove':reviewMove();break;
   case 'refresh':if(!busy)load();break;
   case 'menu':menu(true);break;
   case 'cancel':if(!posting)sheet.close();break;
   case 'confirm':confirmAction();break;
   case 'submit':submit();break;
  }
 });
 sheet.addEventListener('close',()=>{if(!sheet.open&&!busy&&!posting&&data&&!snapshotCurrent())load()});
 sheet.addEventListener('cancel',e=>{if(posting)e.preventDefault()});
 document.addEventListener('keydown',e=>{if(e.key==='Escape'&&$('#side').classList.contains('open')){menu(false);$('.menu').focus()}});
 document.addEventListener('change',e=>{
  switch(e.target.id){
   case 'switchFirm':
    if(!data?.demo||busy||posting||!['atlas','orion'].includes(e.target.value))return;
    platformCode=e.target.value;data=desk=selected=null;receipts=[];archive={kind:'transfers',q:'',index:0};historyRevision++;load();break;

  }
 });
 setInterval(()=>{
  if(!data||posting||busy)return;
  if(Date.now()-fetchedAt>18000&&!sheet.open&&!document.hidden&&(document.activeElement===main||!document.activeElement.closest('main,dialog,nav')))load();
  else if(!stale)expireView();
 },1000);
 document.addEventListener('visibilitychange',()=>{if(!document.hidden&&!posting&&!busy){expireView();if(!busy&&!sheet.open)load()}});
 window.addEventListener('focus',expireView);
 window.addEventListener('pageshow',e=>{if(e.persisted)location.reload()});
 route();load();
}

// Persist only opaque request keys. The authenticated API is the source of truth for results.
function prefix(){return receiptScope()+encodeURIComponent(data.platform)+'.'}
const receiptLifetime=24*60*60*1000;
function receiptScope(){return 'custody.request.'+encodeURIComponent(data.demo?'demo':data.session_scope)+'.'}
function remember(key){
 try{sessionStorage.setItem(prefix()+key,'pending:'+Date.now())}catch{throw Error('STORAGE_REQUIRED')}
}
function forget(key){sessionStorage.removeItem(prefix()+key)}
function markDone(key){sessionStorage.setItem(prefix()+key,'accepted:'+Date.now())}
async function refreshReceipts(n){
 let keys=[];
 try{
  const p=prefix();
  for(const k of Object.keys(sessionStorage)){
   if(!k.startsWith('custody.request.')||!/[.][a-f0-9]{32}$/.test(k))continue;
   const [,ts]=String(sessionStorage.getItem(k)).split(':');
   if(!k.startsWith(receiptScope())||!Number.isSafeInteger(Number(ts))||Date.now()-Number(ts)>=receiptLifetime||Number(ts)>Date.now())sessionStorage.removeItem(k);
   else if(k.startsWith(p)&&/^[a-f0-9]{32}$/.test(k.slice(p.length)))keys.push(k);
  }
  const accepted=keys.filter(k=>sessionStorage.getItem(k)?.startsWith('accepted:'));
  accepted.slice(0,-8).forEach(k=>sessionStorage.removeItem(k));
  keys=keys.filter(k=>sessionStorage.getItem(k)?.startsWith('pending:')).concat(accepted.slice(-8)).map(k=>k.slice(p.length));
 }catch{receipts=[];return}
 const results=await Promise.all(keys.slice(0,16).map(async key=>{
  try{
   const r=await readApi('receipts/'+key);
   if(n===revision&&r.found===true&&!sessionStorage.getItem(prefix()+key)?.startsWith('accepted:'))markDone(key);
   return {key,found:r.found,route:r.route,ref:r.ref,state:r.state};
  }catch{return {key,found:null}}
 }));
 if(n===revision)receipts=results;
}
function tableActions(){
 const actions=page==='wallets'&&hasRole('maker')?button('Cüzdan oluştur','desk-wallet','primary'):page==='alerts'?link('cases'):page==='transfers'?link('approvals'):page==='reconciliations'?link('books'):'';
 return (actions?'<div class="actionLine">'+actions+'</div>':'')+(page==='transfers'&&desk?panel('Zincir takibi','<details><summary class="tools link">Son işlemleri göster</summary>'+grid('Kayıtlar',desk.blockchain,i=>button('İncele','desk-chain:'+i,'link'))+'</details>'):'');
}
function deskBanner(){
 const unresolved=receipts.filter(r=>!r.found);
 return (!desk?'<p class="notice amber">Yönetim verisi alınamadı. '+(hasRole('risk')?link('history'):'')+'</p>':'')+
 (desk?.frozen?'<p class="notice red">Platform donduruldu. '+(hasRole('risk')?link('emergency'):'')+'</p>':'')+
 (unresolved.length?'<p role="alert" class="notice amber">Teyit bekleyen talepler var. Yeniden göndermeyin. <a href="#receipts" class="link">Talep takibi</a></p>':'');
}
function panel(label,inside,actions=''){
 return '<section class="panel"><div class="heading"><h2>'+esc(label)+'</h2>'+actions+'</div>'+inside+'</section>';
}
function grid(title,records,actions,bar='',cols){
 if(!Array.isArray(records))return panel(title,empty('Veri alınamadı'),bar);
 const keys=cols||[...new Set(records.flatMap(r=>Object.keys(r)))];
 return panel(title,!records.length?empty():'<div class="scroll" tabindex="0" role="region" aria-label="'+esc(title)+'"><table class="deskGrid"><thead><tr>'+(actions?'<th>İşlem</th>':'')+keys.map(k=>'<th>'+esc(labels[k]||k.replaceAll('_',' '))+'</th>').join('')+'</tr></thead><tbody>'+records.map((r,i)=>'<tr>'+(actions?'<td>'+actions(i,r)+'</td>':'')+keys.map(k=>'<td>'+display(k,r[k])+'</td>').join('')+'</tr>').join('')+'</tbody></table></div>',bar);
}
function display(k,v){
 if(v==null)return '—';
 if(['state','status'].includes(k))return badge(v);
 return esc(translated(k,v));
}
function line(label,value){
 return '<dt>'+esc(label)+'</dt><dd>'+esc(value)+'</dd>';
}
function workspace(){
 if(page==='receipts'){
  return grid('Son 8 kabul ve teyit bekleyenler',receipts.map(r=>({...r,found:r.found?'Bulundu':r.found===false?'Henüz kayıt yok':'Sorgu başarısız'})),null,button('Durumu sorgula','refresh'));
 }
 if(page==='history')return historyPanel();
 if(page==='approvals'&&!desk)return empty('Onay listesi yüklenemedi. Yenile düğmesiyle tekrar deneyin.');
 if(page==='approvals'&&!hasRole('risk'))return '';
 if(!desk)return empty('Yönetim verileri için yenileyin.');
 switch(page){
 case 'approvals':return (desk.policyReceipts?.length?grid('Ripple kayıtları',desk.policyReceipts,i=>button('İncele','desk-receipt:'+i,'link')):'')+grid('Değişiklik geçmişi',desk.changes);
 case 'treasury':return grid('Sıcak rezerv • son 24 saatlik gerçekleşmiş çıkış karşılaştırması',stale?null:desk.liquidity,null,link('balances'))+grid('Ağ ücretleri',desk.fees)+grid('İşlem ücretleri ve ağ kaynakları',desk.telemetry?.filter(t=>['GAS','UTXO','NONCE'].includes(t.component)));
 case 'books':return grid('Kapanış kayıtları',desk.books,i=>button('Kontrol et','desk-book:'+i,'link'),link('reconciliations'));
 case 'reports':return shiftReport();
 case 'cases':return grid('Açık vakalar',caseQueue(),i=>button('Yönet','desk-queue:'+i,'link'),link('alerts'))+
   grid('Vaka geçmişi',desk.cases,i=>button('Yönet','desk-case:'+i,'link'));
 case 'emergency':return panel('Platform • '+data.platform,'<div class="body"><p>Platform kapsamındaki dondurmayı kaldırmak için iki bağımsız onay gerekir. Kapsam durdurmaları ayrıca yönetilir.</p></div>',desk.frozen?button('Açılış talebi','desk-unfreeze','primary'):button('Platformu dondur','desk-freeze','danger'))+
 grid('Kapsam durdurmaları',desk.stops,i=>button('Açılış talebi','desk-release:'+i,'link'),button('Kapsamı durdur','desk-stop'));
 case 'settings':return grid('Ek kontroller',desk.controls,null,button('Değişiklik öner','desk-change','primary'))+grid('Ağ politikaları',desk.policies)+grid('Risk profilleri',desk.risk_profiles)+grid('Hedef adresler',desk.addresses)+grid('Değişiklik talepleri',desk.changes);
 case 'platform':return panel(data.platform,'<div class="body"><p>'+(data.demo?'İzole demo • roller sentetiktir.':'Kurumsal oturum tarafından belirlenen kapsam.')+'</p></div>',desk.frozen?badge('FROZEN'):badge('ACTIVE'))+grid('Erişim kayıtları',desk.access,null,button('İstemci kısıtı','desk-client'))+grid('Kapsam politikaları',desk.policies);
 case 'health':return grid('Bileşenler',desk.health,null,link('nodes'))+grid('Sistem ve kurtarma ölçümleri',desk.telemetry)+grid('Entegrasyonlar',desk.integrations);
 case 'bridge':return panel('Teslim zinciri','<div class="pipeline">'+['Ripple','RabbitMQ','Saklama','Yayın kuyruğu','Kafka'].map(esc).join(icon('arrow'))+'</div>')+grid('Olaylar ve teslimat',desk.integrations);
 }
}
function caseQueue(){
 const latest=new Map();
 for(const row of desk?.cases||[])if(!latest.has(row.id))latest.set(row.id,row);
 return [...latest.values()].filter(r=>!['CLOSED','FALSE_POSITIVE'].includes(r.state)).map(r=>({
  id:r.id,state:r.state,owner:r.owner,updated:r.updated,
  'Son işlemden beri (dk)':Math.max(0,Math.floor((data.observed_at-r.updated)/60))
 })).sort((a,b)=>a.updated-b.updated);
}
function shiftReport(){
 const stats=[
  ['Teyitsiz gönderim',data.reconciliations.length],['Açık alarm',data.alerts.filter(r=>!r.acked_at).length],
  ['Açık vaka',caseQueue().length],['Durdurucu düğüm',data.nodes.filter(r=>r.blocking).length],
  ['Durdurulan kapsam',desk.stops?.length],['Kontrol gerektiren kapanış',desk.books?.filter(r=>r.comparison!=='MATCH').length]
 ];
 return panel(data.platform+' · '+(data.demo?'Demo · ':'')+exactTime(data.observed_at),
  '<div class="body"><p>Rapor yüklenen kayıtlarla sınırlı. Tam denetim dökümü için kaynak defterlerini kullanın.</p><dl>'+
  stats.map(([k,v])=>line(k,v)).join('')+'</dl></div>',button('Yazdır','print'))+
  grid('İncelenecek mutabakatlar',desk.books?.filter(r=>r.comparison!=='MATCH'),null,link('books'),
  ['network','mode','wallet','business_day','comparison','status'])+
  grid('Devir bekleyen vakalar',caseQueue(),null,link('cases'))+
  grid('Açık kapsam durdurmaları',desk.stops,null,link('emergency'),['scope','target','created']);
}
function historyPanel(){
 const kinds={transfers:'Transferler',wallets:'Cüzdanlar',alerts:'Alarmlar',events:'Denetim kayıtları',intents:'Varlık talepleri',reconciliations:'Mutabakat'};
 return '<section class="panel"><form id="historyForm" class="tools"><select aria-label="Kayıt türü" name="kind">'+options(kinds,archive.kind)+'</select><input type="search" aria-label="Geçmişte ara" name="q" value="'+esc(archive.q)+'" maxlength="64" placeholder="Kimlik veya arama terimi"><button class="primary">Ara</button></form><div id="past" aria-live="polite">'+archiveTable()+'</div></section>';
}
function archiveTable(){
 return archive.error?empty(archive.error):archive.rows?grid('Sayfa '+(archive.index+1),archive.rows,['wallets','transfers','intents'].includes(archive.kind)?i=>button('İncele','desk-past:'+i,'link'):null,'<div class="row">'+(archive.index?button('Önceki','desk-prev'):'')+(archive.more?button('Sonraki','desk-next'):'')+'</div>'):empty('Tüm kayıtları getirmek için alanı boş bırakıp Ara düğmesini kullanın.');
}
async function searchPast(index){
 const id=++historyRevision, source=data.platform;
 if(!/^[a-zA-Z0-9._-]{0,64}$/.test(archive.q)){ $('#past').innerHTML=empty('Harf (A-Z), rakam, nokta, tire ve alt çizgi kullanın.');return; }
 const {kind,q}=archive;
 $('#past').innerHTML=empty('Aranıyor…');
 try{
  const {platform,rows,more}=await readApi('history/'+kind+'/'+index+'/'+(q||'_'));
  if(id!==historyRevision||source!==data?.platform)return;
  if(platform!==source||!Array.isArray(rows))throw Error('PLATFORM');
  archive={kind,q,index,rows,more};
 }catch{if(id!==historyRevision)return;archive={kind,q,index,error:'Arama tamamlanamadı.'}}
 if($('#past'))$('#past').innerHTML=archiveTable();
}
function choose(name,label,items){
 return '<label>'+esc(label)+'<select name="'+name+'" required>'+options(items,'')+'</select></label>';
}
function field(name,label,min=1,max=240){
 return '<label>'+esc(label)+'<input name="'+name+'" required minlength="'+min+'" maxlength="'+max+'" autocomplete="off"></label>';
}
function formDialog(title,path,content,defaults={},hint=''){
 if(!data||busy||posting||!snapshotCurrent()){toast('Önce görünümü yenileyin.');return}
 const firm=data.platform;
 selected={k:'desk',platform:firm,key:crypto.randomUUID().replaceAll('-',''),action:title};
 sheet.innerHTML='<div class="heading"><h2 id="dialog-title">'+esc(title)+'</h2>'+button('Kapat','cancel')+'</div><div class="body"><p class="notice blue">'+esc(firm)+(hint?' · '+esc(hint):'')+'</p><form id="deskForm">'+content+'</form><div id="message" role="alert"></div><div class="actions">'+button('Vazgeç','cancel')+(path?'<button class="primary" form="deskForm">İşlemi incele</button>':'')+'</div></div>';
 sheet.showModal();
 $('#deskForm').onsubmit=async e=>{
  e.preventDefault();
  if(!path||busy||posting||selected?.request)return;
  const state=selected,form=e.currentTarget;
  if(!snapshotCurrent()){
   await load();
   if(!sheet.open||selected!==state||firm!==data?.platform||!desk)return;
  }
  const body={...defaults};
  for(const [k,v] of new FormData(form)){
   if(k==='checker'){state.checker=v;continue}
   if(!v.trim()||(['note','reason'].includes(k)&&v.trim().length<5)){ $('#message').textContent='Not ve gerekçeler için en az 5 karakter girin.';return}
   body[k]=v.trim();
  }
  state.request=[path,body];
  form.querySelectorAll('input,select').forEach(el=>el.disabled=true);
  form.insertAdjacentHTML('beforeend','<dl>'+Object.entries(body).map(([k,v])=>line(labels[k]||k,translated(k,v))).join('')+'</dl>');
  confirmAction();
 };
}
function caseForm(id){
 formDialog('Vaka incelemesi','operations/cases/'+id,'<p>'+esc(id)+'</p>'+choose('state','Yeni durum',{OPEN:'Açık',INVESTIGATING:'İncelemede',ESCALATED:'Üst ekibe iletildi',CLOSED:'Kapatıldı',FALSE_POSITIVE:'Yanlış alarm'})+field('note','İnceleme notu',5),{},'Kayıt mevcut operatöre atanır. Hassas veri yazmayın.');
}
function deskAction(action){
 const [kind,i]=action.split(':');
 if(['prev','next'].includes(kind)){searchPast(archive.index+(kind==='prev'?-1:1));return}
 if(!desk||busy||posting||!snapshotCurrent()){toast('Önce görünümü yenileyin.');return}
 const networks=Object.fromEntries(data.networks.map(n=>[n.network,network(n.network)]));
 const modes={hot:'Sıcak',cold:'Soğuk'}, reason=field('reason','Gerekçe',5);
 switch(kind){
 case 'receipt':case 'chain':case 'past':{const r=(kind==='receipt'?desk.policyReceipts:kind==='chain'?desk.blockchain:archive.rows)[i];formDialog('İşlem özeti',null,'<dl>'+Object.entries(r).map(([k,v])=>line(labels[k]||k,translated(k,v))).join('')+'</dl>');attachPolicy(r.id);break}
 case 'book':{
  const wallet=desk.books[i].wallet;
  formDialog('Gün sonu kontrolü','wallets/'+wallet+'/reconciliation','<p>'+esc(wallet)+'</p><p>Bağımsız kapanış kayıtlarıyla mutabakatı çalıştırın.</p>');break;
 }
 case 'queue':caseForm(caseQueue()[i].id);break;
 case 'case':caseForm(desk.cases[i].id);break;
 case 'wallet':formDialog('Cüzdan oluşturma talebi','wallets',choose('network','Ağ',networks)+choose('mode','Cüzdan türü',modes));break;
 case 'freeze':formDialog('Platformu dondur','freeze','<p role="alert" class="notice red">Yeni gönderimler durur. Başlamış işlemler devam edebilir.</p>');break;
 case 'unfreeze':formDialog('Dondurma kaldırma talebi','unfreeze-requests','<p>Riskin giderildiğini ve açık işlemleri kontrol edin.</p>');break;
 case 'release':{
  const s=desk.stops[i];
  formDialog('Kapsamı açma talebi','operations/changes','<p>'+esc(text(s.scope))+' · '+esc(s.target)+'</p>'+reason,{kind:'RELEASE',target:s.id,value:'RESUME'});break;
 }
 case 'approval':{
  const a=desk.approvals[i], local=['unfreeze','change'].includes(a.kind);
  const summary='<dl>'+Object.entries(a).filter(([k])=>k!=='approvals'||local).map(([k,v])=>line(labels[k]||k,translated(k,v))).join('')+'</dl>';
  if(!hasRole('checker')||!local||a.state!=='PENDING'){formDialog('Talep özeti',null,summary,{},local?'Karar yetkisi bağımsız onaycıya aittir.':'Onayları Ripple yönetir.');if(!local)attachPolicy(a.id);break}
  const base=a.kind==='change'?'operations/changes':'unfreeze-requests';
  formDialog('Yerel kontrol kararı',base+'/'+a.id+'/decisions',summary+(data.demo?choose('checker','Demo onaycısı',{'1':'Onaycı 1','2':'Onaycı 2'}):'')+choose('decision','Karar',{'':'Karar seçin',approve:'Onayla',reject:'Reddet'}),{digest:a.digest},'Talep içeriği ile özeti doğrulayın.');break;
 }
 case 'client':case 'change':case 'stop':{
  const stop=kind==='stop', client=kind==='client';
  const choices=stop?{NETWORK:'Ağ',MODE:'Cüzdan türü',WALLET:'Cüzdan',ASSET:'Varlık',WITHDRAWAL:'Tüm çıkışlar'}:client?{BLOCK_CLIENT:'İstemci engelle',RESTORE_CLIENT:'İstemci engelini kaldır'}:{SINGLE_LIMIT:'İşlem limiti',DAILY_LIMIT:'Günlük limit',MIN_RESERVE:'Minimum rezerv',HOT_TARGET:'Sıcak cüzdan hedefi',DENY_ADDRESS:'Adresi engelle',ALLOW_ADDRESS:'Adres engelini kaldır'};
  formDialog(stop?'Kapsamı durdur':'Yerel kontrol değişikliği',stop?'operations/stops':'operations/changes',choose(stop?'scope':'kind','Kontrol türü',choices)+'<div id="dependent"></div>'+reason,{},stop?'Seçilen kapsamdaki çıkışlar etkilenir.':'Bu kontrol Ripple onay politikası kurallarını değiştirmez.');
  const select=$('#deskForm select');
  if(!select)return;
  const onType=()=>{
   const k=select.value, target=(opts)=>choose('target','Hedef',opts);
   let html=target(networks);
   if(k==='MODE')html=target(modes);
   if(k==='WALLET')html=field('target','Cüzdan kimliği',32,32);
   if(k==='ASSET')html=target(Object.fromEntries(data.networks.map(n=>[n.asset,n.asset])));
   if(k==='WITHDRAWAL')html=target({all:'Tüm çıkışlar'});
   if(client)html=field('target','Kayıtlı talep sahibi istemci kimliği',1,128)+choose('value','Değer',k==='BLOCK_CLIENT'?{BLOCK:'Engelle'}:{RESTORE:'Engeli kaldır'});
   if(k.endsWith('ADDRESS'))html+=field('value','Adres',1,128);
   if(k==='HOT_TARGET')html+='<label>Hedef (%)<input name="value" type="number" min="1" max="99" required></label>';
   if(['SINGLE_LIMIT','DAILY_LIMIT','MIN_RESERVE'].includes(k)){
    html=target(Object.fromEntries(Object.entries(networks).flatMap(([n,label])=>Object.entries(modes).map(([m,t])=>[n+'.'+m,label+' • '+t]))))+'<label>Tutar (atomik birim)<input name="value" inputmode="numeric" pattern="[1-9][0-9]{0,34}" required></label>';
   }
   $('#dependent').innerHTML=html;
  };
  select.onchange=onType;onType();break;
 }
 }
}

function attachPolicy(id){
 if(!sheet.open||!id||!hasRole('risk'))return;
 const host=document.createElement('section');
 host.id='policyDetail';host.setAttribute('aria-label','Ripple onay politikası');
 const title=document.createElement('div');
 title.className='flowTitle';
 title.innerHTML='<h3>Ripple onay politikası '+(data.demo?badge('Demo','blue'):'')+'</h3><button type="button" class="link">'+icon('refresh')+' Yenile</button>';
 const view=document.createElement('div');
 view.setAttribute('aria-live','polite');
 host.append(title,view);sheet.querySelector('.body').prepend(host);
 const firm=data.platform;
 let version=0;
 const current=n=>sheet.open&&host.isConnected&&n===version&&firm===data?.platform;
 const failed=n=>{if(current(n))view.innerHTML='<p role="alert" class="notice amber">Güncel onay durumu doğrulanamadı.</p>'};
 async function queryPolicy(){
  const n=++version;
  view.innerHTML='<p>Güncel onay durumu sorgulanıyor…</p>';
  try{
   if(!/^[a-f0-9]{32}$/.test(id))throw Error();
   const p=await readApi('policy/'+id);
   if(!current(n))return;
   const now=Date.now(),expires=p.observed_at*1000+30000;
   if(p.id!==id||!Number.isSafeInteger(p.observed_at)||expires<=now||expires>now+35000||!Array.isArray(p.steps))throw Error();
   view.innerHTML=policyMarkup(p)+'<small>Gözlem · '+exactTime(p.observed_at)+' · Sorgu · '+exactTime(now/1000)+'</small>';
   setTimeout(()=>failed(n),expires-now);
  }catch{failed(n)}
 }
 title.querySelector('button').onclick=queryPolicy;
 queryPolicy();
}
function exactTime(ts){return ts?new Date(ts*1000).toLocaleString('tr-TR'):'—'}
function policyMarkup(p){
 const states=['OPEN','FAILED','EXECUTING','EXECUTED','PROCESSING','PENDING','APPROVED','REJECTED','SKIPPED','EXPIRED','NOT_SUBMITTED'];
 const flag=x=>{
  if(!states.includes(x))throw Error();
  return badge(x,['APPROVED','EXECUTED'].includes(x)?'teal':['REJECTED','EXPIRED','FAILED'].includes(x)?'red':'amber');
 };
 const person=a=>{
  if(!['USER','GROUP'].includes(a.type))throw Error();
  return '<div class="row"><div><b>'+esc(a.name)+'</b><small>'+(a.type==='GROUP'?'Grup':'Kişi')+' · '+exactTime(a.updated_at)+'</small></div><span class="push">'+(a.state?flag(a.state):'')+'</span></div>';
 };
 return '<div class="row"><b>'+esc(p.policy)+'</b>'+flag(p.state)+'</div>'+p.steps.map((step,i)=>{
  if(step.required!==null&&(!Number.isSafeInteger(step.required)||step.required<0)||!Array.isArray(step.approvers))throw Error();
  return '<article><h3>'+ (i+1)+' · '+esc(step.name)+' '+(step.state?flag(step.state):'')+'</h3><small>Gereken onay · '+(step.required??'Belirtilmedi')+'</small>'+(!step.approvers.length?'<small>Bu adımda henüz bir karar görünmüyor.</small>':'')+
   step.approvers.map(person).join('')+'</article>';
 }).join('')+(p.remaining?.length?'<article><h3>Açık adımda onay verebilenler</h3><small>Yetkili kişi veya grupların tümünün onayı gerekmeyebilir.</small>'+p.remaining.map(person).join('')+'</article>':'');
}
