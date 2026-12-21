import {Records} from './records.jsx';
import {useEffect,useRef,useState} from 'react';
import {LayoutDashboard,ShieldCheck,Wallet,ArrowLeftRight,Scale,Coins,TriangleAlert,Network,History,
 BookOpen,FileCheck2,Activity,Layers3,Settings2,Landmark,ReceiptText,RadioTower,FileChartColumn,
 ScrollText,BriefcaseBusiness,ShieldAlert,Search,Bell,ChevronRight,ChevronDown,Menu,ArrowUpRight,
 RefreshCw,ArrowRight,Clock3,Building2,PanelLeftClose,PanelLeftOpen,Flame,Snowflake,X} from 'lucide-react';
import {ResponsiveContainer,AreaChart,Area,XAxis,YAxis,CartesianGrid,Tooltip,PieChart,Pie} from 'recharts';

const icons={home:LayoutDashboard,approvals:FileCheck2,receipts:ReceiptText,wallets:Wallet,transfers:ArrowLeftRight,
 balances:Scale,treasury:Landmark,assets:Coins,reconciliations:Layers3,books:BookOpen,alerts:TriangleAlert,
 cases:BriefcaseBusiness,emergency:ShieldAlert,settings:Settings2,nodes:Network,health:Activity,bridge:RadioTower,
 platform:Building2,events:ScrollText,history:History,reports:FileChartColumn};
const openAlerts=data=>data?.alerts.filter(r=>!r.acked_at)??[];
function Glyph({name,...props}){const I=icons[name];return <I size={18} {...props}/>}

export function Side({data,desk,pages,sections,allowed,page}){
 const counts={approvals:desk?.approvals?.length,alerts:openAlerts(data).length};
 return <>
  <a className="brand" href={'#'+allowed[0]} aria-label="Saklama Merkezi">
   <svg width="36" height="40" viewBox="0 0 36 40" fill="none" aria-hidden="true">
    <path d="M18 0 35 7v12q0 12-17 21Q1 31 1 19V7Z" fill="#004587"/>
    <path d="m18 6 11 5-11 5-11-5Z" fill="white"/>
    <path d="m7 14 9.5 4.4V32Q7 26 7 19Z" fill="#87c8ff"/>
    <path d="m29 14-9.5 4.4V32Q29 26 29 19Z" fill="#32dbc4"/>
   </svg><strong>Saklama<span> Merkezi</span></strong>
  </a>
  <nav aria-label="Operasyonlar">{allowed.map(k=><div key={k}>
    {sections[k]&&<div className="group">{sections[k]}</div>}
    <a href={'#'+k} aria-label={pages[k]} title={pages[k]} aria-current={page===k?'page':undefined}>
      <Glyph name={k}/><span>{pages[k]}</span>{counts[k]>0&&<b className={'navCount '+k}>{counts[k]}</b>}
    </a></div>)}</nav>
  <footer id="platform"><div className="roleIcon"><ShieldCheck size={20}/></div><div><b>{data?.demo?'Demo oturumu':({maker:'Talep oluşturan',risk:'Risk uzmanı',checker:'Onaycı'})[data?.role]||'Oturum'}</b><small>{data?.demo?'İzole ortam':data?.platform}</small></div></footer>
 </>;
}

function Finder({pages,allowed}){
 const box=useRef(),input=useRef();
 const [q,setQ]=useState('');
 function show(){if(document.querySelector('dialog[open]'))return;setQ('');box.current.showModal();input.current.focus()}
 useEffect(()=>{
  function shortcut(e){if((e.ctrlKey||e.metaKey)&&e.key.toLowerCase()==='k'){e.preventDefault();show()}}
  window.addEventListener('keydown',shortcut);return ()=>window.removeEventListener('keydown',shortcut)
 },[]);
 const shown=allowed.filter(k=>pages[k].toLocaleLowerCase('tr').includes(q.trim().toLocaleLowerCase('tr')));
 return <><button className="finder" aria-label="Sayfa ara" onClick={show}><Search size={16}/><span>Sayfa ara…</span><kbd>⌘ K</kbd></button>
 <dialog ref={box} className="jump" aria-label="Sayfa ara"><div><Search size={18}/>
 <input aria-label="Sayfa adı" type="search" ref={input} placeholder="Sayfa adı yazın…" value={q} onChange={e=>setQ(e.target.value)}
 onKeyDown={e=>{if(e.key==='Enter'&&shown.length){box.current.close();location.hash=shown[0]}}}/>
 <button aria-label="Kapat" onClick={()=>box.current.close()}><X size={16}/></button></div>
 {shown.map(k=><a key={k} href={'#'+k} onClick={()=>box.current.close()}><Glyph name={k}/>{pages[k]}<ChevronRight size={15}/></a>)}
 {!shown.length&&<p className="empty">Eşleşen sayfa yok.</p>}</dialog></>
}

export function Bar(m){
 const {allowed,data,busy,platformCode}=m;
 const [slim,toggle]=useState(false);
 return <>
 <button className="iconBtn menu" aria-label="Menüyü aç" data-action="menu"><Menu size={21}/></button>
 <button className="iconBtn collapse" aria-label={slim?'Menüyü genişlet':'Menüyü daralt'} onClick={()=>{toggle(!slim);document.body.classList.toggle('compact',!slim)}}>
 {slim?<PanelLeftOpen size={19}/>:<PanelLeftClose size={19}/>}</button>
 <div className="organization"><Building2 size={17}/>
 {data?.demo?<><select aria-label="Demo platformu" id="switchFirm" key={platformCode} defaultValue={platformCode} disabled={busy}><option value="atlas">Atlas Trading</option><option value="orion">Orion</option></select><ChevronDown size={14}/></>:<strong>{data?.platform||'Saklama Merkezi'}</strong>}</div>
 {data?.demo&&<span className="sandbox">Demo</span>}
 <div className="push"/><Finder {...m}/>
 {allowed.includes('alerts')&&<a className="notify" href="#alerts" aria-label="Alarmlar"><Bell size={20}/>{openAlerts(data).length>0&&<i/>}</a>}
 <span className="initials" title={data?.platform}>{data?.platform?.split(/\s+/).map(s=>s[0]).join('').slice(0,2).toLocaleUpperCase('tr')||'–'}</span>
 </>;
}

function Metrics({data}){
 const {wallets,transfers,nodes}=data,alerts=openAlerts(data);
 const pending=transfers.filter(x=>['PENDING','READY','UNKNOWN'].includes(x.state)).length;
 const cards=[
  ['wallets','Toplam cüzdan',wallets.length,wallets.filter(x=>x.state==='ACTIVE').length+' aktif · '+data.networks.length+' ağ'],
  ['transfers','Transferler',transfers.length,pending+' işlem bekliyor'],
  ['alerts','Açık alarm',alerts.length,alerts.filter(x=>x.code==='ANOMALY'||x.reason?.startsWith('ANOMALY_')).length+' anomali bildirimi'],
  ['nodes','Senkronize düğüm',nodes.filter(x=>x.status==='SYNCED').length,nodes.filter(x=>x.blocking).length+' kesici durum']];
 return <section className="kpis" aria-label="Operasyon özeti">{cards.map(([k,label,value,note])=>
  <a className={'kpi '+k} key={k} href={'#'+k}>
  {k==='wallets'&&<svg viewBox="0 0 200 140" preserveAspectRatio="none" className="waves" aria-hidden="true">{Array.from({length:19},(_,i)=><path key={i} fill="none" stroke="currentColor" d={'M'+(20+i*5)+' 160 C 145 '+(95+i*2)+' 90 '+(36+i*4)+' 210 '+(14+i*5)}/>)}</svg>}
  <div className="kpiHead"><i><Glyph name={k} size={19}/></i>{label}<ArrowUpRight size={16}/></div>
  <strong>{value}{k==='nodes'&&<em> / {nodes.length}</em>}</strong><small>{note}</small></a>)}</section>
}
const blue='#1667ce',mint='#0db39e';
function Movements({data,period,changePeriod}){
 const series=Array.from({length:period},(_,i)=>{
  const d=new Date(data.observed_at*1000);d.setDate(d.getDate()+i-period+1);
  const day=data.transfers.filter(r=>new Date(r.created*1000).toDateString()===d.toDateString());
  return {label:d.toLocaleDateString('tr-TR',{day:'numeric',month:'short'}),cold:day.filter(x=>x.mode==='cold').length,hot:day.filter(x=>x.mode==='hot').length}
 });
 return <section className="surface movements">
 <div className="sectionTop"><h2>Transfer hareketleri</h2><div className="period" aria-label="Grafik dönemi">{[7,14,30].map(v=>
 <button key={v} aria-pressed={v===period} onClick={()=>changePeriod(v)}>{v} gün</button>)}</div></div>
 <div className="series"><span>Soğuk</span><span>Sıcak</span></div>
 <div className="plot" aria-label="Günlük transfer adetleri"><ResponsiveContainer width="100%" height="100%" minWidth={0}>
 <AreaChart data={series} margin={{top:10,left:0,right:21,bottom:2}}>
 <defs>{[blue,mint].map((c,i)=><linearGradient id={'fill'+i} key={c} x1="0" y1="0" x2="0" y2="1"><stop offset="0%" stopColor={c} stopOpacity={.21}/><stop offset="100%" stopColor={c} stopOpacity={.012}/></linearGradient>)}</defs>
 <CartesianGrid vertical={false} strokeDasharray="4 4" stroke="#dee6f2"/>
 <XAxis dataKey="label" tickLine={false} axisLine={false} tickMargin={10} tick={{fontSize:11,fill:'#677990'}} minTickGap={18}/>
 <YAxis allowDecimals={false} tickLine={false} axisLine={false} tick={{fontSize:11,fill:'#677990'}} width={32} tickMargin={9}/>
 <Tooltip contentStyle={{border:'1px solid #dfe6ef',borderRadius:12,fontSize:12,boxShadow:'0 6px 22px #11254212'}}/>
 {['cold','hot'].map((k,i)=><Area key={k} dataKey={k} name={i?'Sıcak':'Soğuk'} type="monotone" fill={'url(#fill'+i+')'} stroke={i?mint:blue} strokeWidth={2.7} activeDot={{r:5}} isAnimationActive={false}/>)}
 </AreaChart></ResponsiveContainer></div></section>
}
function WalletMix({data}){
 const n=data.wallets.length;
 const parts=['cold','hot'].map((mode,i)=>({name:i?'Sıcak cüzdan':'Soğuk cüzdan',value:data.wallets.filter(w=>w.mode===mode).length,fill:i?mint:blue}));
 return <section className="surface mix"><div className="sectionTop"><h2>Cüzdan dağılımı</h2><a href="#balances" aria-label="Varlık dengesi"><ArrowUpRight size={18}/></a></div>
 <div className="donut"><PieChart width={166} height={166}><Pie data={parts} dataKey="value" innerRadius={60} outerRadius={80} startAngle={90} endAngle={-270} paddingAngle={3} cornerRadius={5} stroke="none" isAnimationActive={false}/></PieChart><div><strong>{n}</strong><small>Cüzdan</small></div></div>
 {parts.map(({name,value},i)=><div className="mixRow" key={name}>{i?<Flame/>:<Snowflake/>}{name}<strong>{value}</strong><span>{n?'%'+Math.round(value*100/n):'—'}</span></div>)}
 </section>
}
function All({to}){return <a className="seeAll" href={'#'+to}>Tümü <ArrowRight size={15}/></a>}
function Recent({data,text,mode,amount,symbols,date,network}){
 const list=data.transfers.map((t,i)=>({t,i})).sort((a,b)=>b.t.created-a.t.created).slice(0,5);
 return <section className="surface recent"><div className="sectionTop"><h2>Son transferler</h2><All to="transfers"/></div>
 <div className="scroll"><table><thead><tr>{['Varlık','Tür','Tutar','Durum','Tarih',''].map(h=><th key={h}>{h}</th>)}</tr></thead>
 <tbody>{list.map(({t,i})=>{
 const [color,symbol]=Object.hasOwn(symbols,t.asset)?symbols[t.asset]:['#004587','•'];
 return <tr key={t.id} data-id={'transfers:'+i}>
 <td><div className="row"><span className="coin" style={{background:color}}>{symbol}</span><div><b>{t.asset}</b><small>{network(t.network)}</small></div></div></td>
 <td>{mode(t.mode)}</td><td><b>{amount(t.amount_atomic,t)}</b></td>
 <td><span className={'badge '+(t.state==='SETTLED'?'teal':t.state==='REJECTED'?'red':'amber')}>{text(t.state)===t.state?'Bilinmeyen durum':text(t.state)}</span></td>
 <td>{date(t.created)}</td><td><button className="link" aria-label={t.asset+' transfer detayı'}><ChevronRight size={16}/></button></td></tr>
 })}</tbody></table></div>{!list.length&&<p className="empty">Henüz transfer yok.</p>}</section>
}
function Alarms({data,text,network,anomaly,date}){
 const alerts=data.alerts.map((r,i)=>({r,i})).filter(x=>!x.r.acked_at).sort((a,b)=>b.r.created-a.r.created).slice(0,5);
 return <section className="surface alarms"><div className="sectionTop"><h2>Açık alarmlar</h2><All to="alerts"/></div>
 {alerts.map(({r,i})=>{
  const important=anomaly(r),Icon=important?ShieldAlert:TriangleAlert;
  return <button key={r.id} data-id={'alerts:'+i}><i className={important?'critical':''}><Icon size={17}/></i>
   <span>{text(important?r.reason||r.code:r.code)}<small>{r.network?network(r.network)+' · ':''}{date(r.created)}</small></span><ChevronRight size={15}/></button>
 })}{!alerts.length&&<p className="empty">Açık alarm yok.</p>}</section>
}

export function Page(m){
 const {title,desc,data,desk,stale,busy,banner,page,content}=m;
 return <>
 <div className="title"><div><h1>{title}</h1><p>{desc}</p></div>
 <div className="row">{data&&<small className="updated"><Clock3 size={14}/>Son güncelleme {new Date(data.observed_at*1000).toLocaleTimeString('tr-TR')}</small>}
 <button data-action="refresh" className="reload" disabled={busy}><RefreshCw size={15}/>{busy?'Yükleniyor':'Yenile'}</button></div></div>
 {stale&&<div role="alert" className="notice red">Güncel veriler alınamadı. Yenileyene kadar işlemler kapalıdır.</div>}
 {data&&<><div dangerouslySetInnerHTML={{__html:banner}}/>
 {page==='home'?<><Metrics {...m}/><div className="overviewGrid"><Movements {...m}/><WalletMix {...m}/><Recent {...m}/><Alarms {...m}/></div></>:<div className="operations">{page==="approvals"&&desk&&<Approvals key={data.session_scope} {...m}/>}<div dangerouslySetInnerHTML={{__html:content}}/>{m.records&&<Records key={data.session_scope} {...m}/>}</div>}</>}
 </>;
}

function Approvals({data,desk,translated,text,date}){
 const risk=data.demo||data.role==='risk';
 const items=(desk.approvals||[]).map((entry,index)=>({...entry,index,local:['unfreeze','change'].includes(entry.kind)}));
 const [local,showLocal]=useState(!risk||items.some(r=>r.local));
 const visible=items.filter(r=>r.local===local);
 return <section className="panel decisions">
 <div className="tabs">{(risk?[true,false]:[true]).map(type=>
   <button key={String(type)} aria-pressed={local===type} onClick={()=>showLocal(type)}>
   {type?<FileCheck2 size={17}/>:<ShieldCheck size={17}/>}{type?'Yerel kararlar':'Ripple onayları'} <b>{items.filter(r=>r.local===type).length}</b></button>)}</div>
 <p>{local?'Bekleyen yönetim taleplerini ve gerekçelerini inceleyin.':'Onaylar Ripple üzerinden yönetilir. Güncel adımları görmek için talebi inceleyin.'}</p>
 {visible.map(r=><button key={r.id} className="decision" data-action={'desk-approval:'+r.index}>
 <i><Glyph name={({asset:'assets',transfer:'transfers',wallet:'wallets'})[r.kind]||'settings'}/></i>
 <span><strong>{translated('kind',r.kind)}</strong><small>{translated('summary',r.summary)}</small><small>{r.maker}{r.expires_at?' · Son karar '+date(r.expires_at):''}</small></span>
 <span className="badge amber">{text(r.state)}</span><ChevronRight size={17}/></button>)}
 {!visible.length&&<div className="empty">Bekleyen talep yok.</div>}
 </section>
}
