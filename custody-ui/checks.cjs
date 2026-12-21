// Run from custody-ui using node checks.cjs. No services or browser required.
const vm=require('node:vm'),assert=require('node:assert/strict');
const React=require('react'),{renderToStaticMarkup}=require('react-dom/server');
const code=require("esbuild").buildSync({entryPoints:[__dirname+"/src/console.jsx"],platform:"node",format:"cjs",bundle:true,packages:"external",jsx:"automatic",write:false}).outputFiles[0].text;
const library={exports:{}};
vm.runInNewContext(code,{require,module:library,exports:library.exports,console});
const {Side,Bar,Page}=library.exports;
const viewOf=(component,m)=>renderToStaticMarkup(React.createElement(component,m));
function mountConsole(m){
 const html=viewOf(Page,m);
 if(target){
  target.main.innerHTML=html;
  target.nav={innerHTML:viewOf(Side,m)};
  target.header=viewOf(Bar,m);
 }
 return html;
}
let target;
const c=vm.createContext({console,AbortSignal,sessionStorage:{setItem(k,v){this[k]=v},getItem(k){return this[k]},removeItem(k){delete this[k]}}});
vm.runInContext(require('fs').readFileSync(__dirname+'/app.js','utf8'),c);
const evaluate=x=>vm.runInContext(x,c);
evaluate(`data={role:'risk',session_scope:'session1',platform:'atlas',networks:[],balances:[],wallets:[],alerts:[],transfers:[],assets:[],nodes:[],events:[],intents:[],reconciliations:[]};
desk={platform:'atlas',approvals:[{id:'synthetic',kind:'asset',summary:'<script>',approvals:400}],policyReceipts:[],risk_profiles:[]};`);
c.window={mountConsole};c.document={};
for (const key of evaluate('pageOrder')){
 const view=evaluate(`page='${key}';render()`);
 assert.ok(view.length);
 assert.ok(!view.includes('<script>'));
 if(key==='approvals')assert.ok(!view.includes('400'));
}
assert.equal(c.translated('summary','bitcoin · cold · ADD BTC'),'Bitcoin · Soğuk · Ekleme BTC');
assert.equal(c.translated('summary','SINGLE_LIMIT · bitcoin.cold → 5 · Deneme'),'İşlem limiti · Bitcoin · Soğuk → 5 · Deneme');
assert.equal(c.translated('id','ACTIVE'),'ACTIVE');
assert.equal(c.translated('state','REBALANCE_UNMATCHED'),'Dengeleme transferinin hedef alacağı eşleşmedi');
assert.equal(c.translated('status','INTENT_UNCONFIRMED'),'Talep teyit edilmedi');
assert.ok(!evaluate("badge('NEW_UNKNOWN_STATE')").includes('NEW_UNKNOWN_STATE'));
assert.equal(evaluate("data.role='maker';allowedPages().join()"),'wallets,balances,assets,receipts');
assert.ok(evaluate("page='wallets';tableActions()").includes('Cüzdan oluştur'));
assert.equal(evaluate("data.role='checker';allowedPages().join()"),'approvals,receipts');
assert.ok(!evaluate("page='approvals';workspace()").includes('Ripple'));
assert.ok(!evaluate("data.role='risk';page='wallets';tableActions()").includes('Cüzdan oluştur'));
evaluate("desk.cases=[{id:'x',state:'CLOSED'},{id:'x',state:'OPEN'}]");
assert.equal(c.caseQueue().length,0);
assert.equal(evaluate("currentHeaders()['X-Expected-Platform']"),'atlas');
assert.equal(evaluate("sameSession(data,{...data})"),true);
assert.equal(evaluate("sameSession(data,{...data,role:'checker'})"),false);
assert.equal(evaluate("sameSession(data,{...data,session_scope:'session2'})"),false);
assert.equal(evaluate("sameSession(data,{...data,platform:'orion'})"),false);
const errors=[...require('node:fs').readFileSync(__dirname+'/../custody-backend/src/main/java/studio/custody/core/CustodyError.java','utf8').matchAll(/^    ([A-Z_]+)\(/gm)].map(x=>x[1]);
const events=require('../custody-backend/src/test/resources/event-actions.json');
for(const code of [...errors,...Object.keys(events),...Object.values(events)])assert.notEqual(c.translated('code',code),code);
const sample={state:'PENDING',policy:'Test',steps:[{required:3,name:'<kural>',approvers:[{name:'<operator>',type:'USER',state:'APPROVED'},{name:'risk',type:'GROUP',state:'PENDING'}]},{required:null,name:'Grup',approvers:[]}]};
sample.steps[0].state='OPEN';
sample.remaining=[{name:'Yetkili <grup>',type:'GROUP',state:'PENDING'}];
const html=c.policyMarkup(sample);
assert.ok(html.includes('Açık adımda onay verebilenler')&&html.includes('Yetkili &lt;grup&gt;'));
for(const state of ['OPEN','APPROVED','REJECTED','FAILED','EXPIRED','EXECUTING','EXECUTED','PROCESSING','PENDING','NOT_SUBMITTED'])assert.ok(c.policyMarkup({...sample,state}));
assert.ok(html.includes('Gereken onay · 3')&&html.includes('Belirtilmedi')&&html.includes('Grup')&&html.includes('Kişi'));
assert.ok(html.includes('&lt;operator&gt;')&&!html.includes('<button'));
assert.throws(()=>c.policyMarkup({...sample,state:'invalid'}));
evaluate(`remember('a'.repeat(32));data.platform='orion'`);
c.fetch=async()=>{throw Error('cross-platform request')};
(async()=>{
 await c.refreshReceipts(0);assert.equal(evaluate('receipts.length'),0);
 evaluate("data.platform='atlas'");
 c.fetch=async(url,opt)=>{assert.ok(url.endsWith('/'+'a'.repeat(32)));assert.equal(opt.cache,'no-store');return {ok:true,json:async()=>({found:true,ref:'origin'})}};
 await c.refreshReceipts(0);assert.equal(evaluate('receipts[0].ref'),'origin');
 evaluate("data.session_scope='session2'");
 await c.refreshReceipts(0);assert.equal(evaluate('receipts.length'),0);
 evaluate("sessionStorage.setItem(prefix()+'b'.repeat(32),'pending:'+(Date.now()-receiptLifetime))");
 await c.refreshReceipts(0);assert.equal(evaluate('receipts.length'),0);
 // Exercise the actual document renderer for the three role-specific responses.
 const nodes={};target=nodes;
 c.document={querySelector:key=>nodes[key]??={}};
 evaluate("data=null;desk=null;page='home'");
 const snap=vm.runInContext("({platform:'atlas',role:'maker',session_scope:'s',observed_at:Math.floor(Date.now()/1000),wallets:[],assets:[],routes:[],networks:[]})",c);
 const desk={platform:'atlas',role:'maker',session_scope:'s',frozen:false};
 const dom=vm.createContext({document:c.document,AbortSignal,sessionStorage:c.sessionStorage,window:{mountConsole,addEventListener(){}},setInterval(){},location:{hash:''},scrollTo(){},console,fetch:async path=>({ok:true,json:async()=>path.endsWith('desk')?{...desk}:{...snap}})});
 c.document.addEventListener=()=>{};
 c.document.querySelector('dialog').addEventListener=()=>{};
 c.document.querySelector('main').focus=()=>{};
 c.document.querySelector('#side').classList={toggle(){}};
 vm.runInContext(require('node:fs').readFileSync(__dirname+'/app.js','utf8'),dom);
 await dom.load();
 assert.ok(nodes.main.innerHTML.includes('Cüzdan oluştur'));
 assert.ok(!nodes.nav.innerHTML.includes('Anomali merkezi'));
 snap.role=desk.role='checker';desk.approvals=[{id:'demo',kind:'change',summary:'HOT_TARGET · bitcoin → 30 · deneme',state:'PENDING'}];
 await dom.load();
 assert.ok(nodes.main.innerHTML.includes('Sıcak cüzdan hedefi'));
 assert.ok(!nodes.main.innerHTML.includes('PENDING'));
 desk.session_scope='wrong';
 await dom.load();assert.ok(nodes.main.innerHTML.includes('işlemler kapalıdır'));
 assert.ok(!nodes.main.innerHTML.includes('deneme'));
 console.log('PASS 21 sayfa, '+errors.length+' hata, '+Object.keys(events).length+' olay, Ripple onay politikası, XSS kaçışları, rol ve oturum ayrımı, talep süresi');
})().catch(e=>{console.error(e);process.exitCode=1});
