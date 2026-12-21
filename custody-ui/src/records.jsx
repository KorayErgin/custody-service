import {useState,useRef} from 'react';
import {Search,ChevronRight,ChevronLeft,SlidersHorizontal} from 'lucide-react';

function Asset({r,data,symbols,network}){
 const a=r.asset||data.networks.find(n=>n.network===r.network)?.asset||'—';
 const [color,symbol]=Object.hasOwn(symbols,a)?symbols[a]:['#004587',a[0]];
 return <div className="row"><span className="coin" style={{background:color}}>{symbol}</span><div><b>{a}</b><small>{network(r.network)}</small></div></div>
}
function Status({x,tone,text}){
 const color=tone||(['ACTIVE','ACCEPTED','SETTLED','ACK','SYNCED'].includes(x)?'teal':['REJECTED','OPEN','NODE_UNSYNCED','NODE_INVALID','FROZEN','BLOCKED'].includes(x)?'red':'amber');
 return <span className={'badge '+color}>{text(x)===x&&/^[A-Z_]+$/.test(x)?'Bilinmeyen durum':text(x)}</span>
}
function fields(k,r,{data,amount,mode,date,network,text,anomaly,symbols}){
 const esc=v=>v??'—',short=v=>v?.length>15?v.slice(0,7)+'…'+v.slice(-5):v??'—';
 const token=r=><Asset {...{r,data,symbols,network}}/>;
 const badge=(x,tone)=><Status {...{x,tone,text}}/>;
 switch(k){
 case 'wallets':if(data.role==='maker'&&!data.demo)return {'Cüzdan':token(r),'Kimlik':esc(short(r.id)),'Tür':mode(r.mode),'Durum':badge(r.state)};
 return {'Cüzdan':token(r),'Kimlik':esc(short(r.id)),'Tür':mode(r.mode),'Toplam':amount(r.units_atomic,r),'Rezerve':amount(r.reserved_atomic,r),'Kullanılabilir':amount(r.available_atomic,r),'Durum':r.available_atomic==null&&r.state==='ACTIVE'?badge('BALANCE_STALE'):badge(r.state)};
 case 'transfers':return {'Varlık':token(r),'İşlem kimliği':esc(short(r.id)),'Tür':mode(r.mode),'Tutar':amount(r.amount_atomic,r),'Durum':badge(r.state),'Tarih':date(r.created)};
 case 'balances':return {'Varlık':token(r),'Tür':mode(r.mode),'Aktif':esc(r.active_wallets),'Toplam':amount(r.units_atomic,r),'Rezerve':amount(r.reserved_atomic,r),'Kullanılabilir':amount(r.available_atomic,r),'Gözlem':r.warning?badge(r.warning):badge('Güncel','teal')};
 case 'assets':return {'Varlık':token(r),'Tür':mode(r.mode),'Durum':r.enabled?badge('ACTIVE'):badge('DISABLED','neutral'),'Talep':r.pending?badge('PENDING'):'—'};
 case 'intents':return {'Varlık':token(r),'Tür':mode(r.mode),'İşlem':esc(text(r.action)),'Talep':esc(short(r.id)),'Durum':badge(r.state),'Tarih':date(r.created)};
 case 'nodes':return {'Ağ':token(r),'Düğüm yüksekliği':esc(r.height),'Ağ yüksekliği':esc(r.tip),'Fark':esc(r.lag),'Durum':badge(r.status),'Etki':r.blocking?badge('Kesici','red'):'—','Gözlem':date(r.observed_at)};
 case 'alerts':return {'Bildirim':esc(text(anomaly(r)?r.reason||r.code:r.code)),'Sınıf':anomaly(r)?badge('Anomali','red'):badge('Operasyon','blue'),'Ağ':esc(network(r.network)),'Tür':mode(r.mode),'Durum':badge(r.acked_at?'ACK':'OPEN'),'Tarih':date(r.created)};
 case 'events':return {'Sıra':esc(r.seq),'Olay':esc(text(r.action_code)),'Aktör':esc(r.actor),'İlgili kayıt':esc(short(r.ref)),'Zaman':date(r.ts)};
 case 'reconciliations':return {'İşlem':esc(short(r.id)),'İşlem türü':esc(text(r.kind)),'Ağ':esc(network(r.network)),'Gönderim':date(r.dispatched),'Tekrar':date(r.retry_at)};
 }
}

export function Records(m){
 const {data,page,filters,network,canCreate,busy,stale,distribution}=m;
 const [q,query]=useState(''),[net,pick]=useState(''),[filter,choose]=useState('');
 const input=useRef();
 return <>
 <section className="panel records">
  <div className="tools">
   <label className="recordSearch"><Search size={16}/><input type="search" ref={input} aria-label="Kayıtlarda ara" placeholder="Kayıtlarda ara…" value={q} onChange={e=>query(e.target.value)}/></label>
   {filters&&<select aria-label="Durum veya tür" value={filter} onChange={e=>choose(e.target.value)}><option value="">Tüm kayıtlar</option>{Object.entries(filters).map(([k,v])=><option key={k} value={k}>{v}</option>)}</select>}
   {page!=='events'&&<select aria-label="Ağ" value={net} onChange={e=>pick(e.target.value)}><option value="">Tüm ağlar</option>{data.networks.map(x=><option key={x.network} value={x.network}>{network(x.network)}</option>)}</select>}
   <button disabled={!(net||filter||q)} onClick={()=>{query('');pick('');choose('');input.current.focus()}}><SlidersHorizontal size={15}/>Temizle</button>
  </div>
  {page==='balances'&&<><div className="flowTitle"><h2>Sıcak ve soğuk dağılımı</h2>{canCreate&&!busy&&!stale&&<button className="primary" data-action="rebalance" data-net={net} data-filter={filter}>Dengeleme talebi</button>}</div>
  <div dangerouslySetInnerHTML={{__html:distribution(net)}}/></>}
  <LedgerTable {...m} kind={page} key={JSON.stringify([q,net,filter])} {...{q,net,filter}}/>
 </section>
 {page==='assets'&&<section className="panel"><div className="heading"><h2>Varlık talepleri</h2></div><LedgerTable {...m} kind="intents"/></section>}
 </>
}

function LedgerTable(m){
 const {kind,data,canCreate,text,mode,anomaly,q='',net,filter}=m;
 const [index,go]=useState(0),scroll=useRef();
 const search=q.trim().toLocaleLowerCase('tr');
 const entries=data[kind].map((r,i)=>({r,i})).filter(({r})=>{
   if(net&&r.network!==net)return false;
   if(filter&&![r.mode,r.state,r.status,r.acked_at?'ack':'open',anomaly(r)?'anomaly':'other',r.enabled?'enabled':'disabled',r.blocking?'blocked':'ok'].includes(filter))return false;
   return !search||[...Object.values(r),text(r.code),text(r.reason),text(r.state),text(r.status),mode(r.mode)].join(' ').toLocaleLowerCase('tr').includes(search)
 });
 if(!entries.length)return <p className="empty">{kind==='intents'?'Henüz varlık talebi yok':'Gösterilecek kayıt yok'}</p>;
 if(['transfers','alerts','intents'].includes(kind))entries.sort((a,b)=>b.r.created-a.r.created);
 const size=15,end=Math.ceil(entries.length/size)-1,n=Math.min(index,end),start=n*size;
 const change=page=>{go(page);scroll.current.scrollTop=0};
 const headers=Object.keys(fields(kind,entries[0].r,m));
 return <><div className="scroll" tabIndex={0} ref={scroll} role="region" aria-label="Kayıtlar">
 <table><thead><tr>{headers.map(h=><th scope="col" key={h}>{h}</th>)}<th scope="col">Ayrıntı</th></tr></thead>
 <tbody>{entries.slice(start,start+size).map(({r,i})=><tr key={r.id||i} data-id={kind+':'+i}>
 {Object.entries(fields(kind,r,m)).map(([key,v])=><td key={key}>{v}</td>)}
 <td><button className="link">{kind==='assets'&&canCreate&&!r.pending?r.enabled?'Çıkar':'Ekle':kind==='alerts'?'İncele':'Detay'}<ChevronRight size={15}/></button></td>
 </tr>)}</tbody></table></div>
 <div className="paging"><span aria-live="polite">{start+1}–{Math.min(start+size,entries.length)} / {entries.length} kayıt</span>
 {end>0&&<><button aria-label="Önceki kayıtlar" disabled={!n} onClick={()=>change(n-1)}><ChevronLeft size={16}/></button>
 {n+1} / {end+1}
 <button aria-label="Sonraki kayıtlar" disabled={n===end} onClick={()=>change(n+1)}><ChevronRight size={16}/></button></>}</div></>
}
