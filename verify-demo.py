"""Run only against the disposable loopback demo with synthetic balances."""
import json, uuid
from urllib.request import Request, build_opener, ProxyHandler
from urllib.error import HTTPError
origin = 'http://127.0.0.1:18180'
opener = build_opener(ProxyHandler({}))
def call(path='operations/overview', body=None, key=None, status=200,firm="atlas",checker=None):
    headers={'Origin':origin,'X-Demo-Platform':firm,'X-Expected-Platform':'Atlas Trading' if firm=='atlas' else firm}
    if checker:headers['X-Demo-Checker']=str(checker)
    if body is not None:
        headers.update({'Content-Type':'application/json','Idempotency-Key':key or uuid.uuid4().hex})
    req=Request(origin+'/bff/'+path,None if body is None else json.dumps(body).encode(),headers)
    try: res=opener.open(req,timeout=10)
    except HTTPError as exc: res=exc
    with res:
        data=json.load(res)
        assert res.status==status,(path,res.status,data.get('error'))
        return data
snapshot=call()
assert snapshot['demo'] is True and snapshot['platform']=='Atlas Trading'
print('PASS overview', {key:len(val) for key,val in snapshot.items() if isinstance(val,list)})
assert len(snapshot['wallets'])==21 and len(snapshot['nodes'])==7
assert all('payload' not in row and 'address' not in row for row in snapshot['transfers'])
for mode in ['hot','cold']:
    route=next(x for x in snapshot['routes'] if x['network']=='bitcoin' and x['mode']==mode)
    order={'wallet':route['wallet'],'target_wallet':route['target_wallet'],'amount_atomic':'100000'}
    key=uuid.uuid4().hex
    path='operations/rebalances'
    first=call(path,order,key)
    assert first['state']=='READY' and call(path,order,key)==first
    assert call(path,dict(order,target_wallet=route['wallet']),status=409)['error']=='REBALANCE_ROUTE'
    print('PASS',mode,'move ready for Policy, replay stable, wrong target blocked')
for action in ['ADD','REMOVE']:
    asset=next(x for x in snapshot['assets'] if x['network']=='ethereum' and x['asset'] in (['TEST','USDT','USDC'] if action=='ADD' else ['DAI']) and not x['pending'])
    body={k:asset[k] for k in ('network','asset','mode')}
    result=call('operations/asset-intents',dict(body,action=action))
    assert result['state']=='READY'
    print('PASS',action,'intent ready for Policy')
alert=next(x for x in snapshot['alerts'] if not x['acked_at'] and x['code']=='ANOMALY')
assert call('alerts/'+alert['id']+'/ack',{})['acknowledged']
row=snapshot['reconciliations'][0]
assert call('reconciliations/'+row['id'],{'digest':row['digest']})['queued']
after=call()
assert len(after['transfers'])==len(snapshot['transfers'])+2 and len(after['intents'])==len(snapshot['intents'])+2
assert any(x['id']==alert['id'] and x['acked_at'] for x in after['alerts'])
print('PASS anomaly acknowledged, reconciliation queued, totals confirmed')
desk=lambda:call("operations/desk")
assert not desk()['frozen']
books=desk()['books']
assert sum(x['comparison']=='MATCH' for x in books)==20 and sum(x['comparison']=='REVIEW' for x in books)==1
wallet=next(x['wallet'] for x in books if x['comparison']=='MATCH')
assert call('wallets/'+wallet+'/reconciliation',{})['current']
assert call('operations/policy/'+first['id'])['state']=='NOT_SUBMITTED'
print('PASS four-source close 20 matched, one mismatch, wallet check, no invented approval')
other=call(firm='orion')
assert {x['id'] for x in other['wallets']}.isdisjoint(x['id'] for x in snapshot['wallets'])
assert call('operations/history/transfers/0/'+first['id'])['rows'][0]['id']==first['id']
assert not call('operations/history/transfers/0/'+first['id'],firm='orion')['rows']
assert call('operations/receipts/'+key)['ref']==first['id']
assert not call('operations/receipts/'+key,firm='orion')['found']
call('operations/policy/'+first['id'],status=404,firm='orion')
for mode in ['cold','hot']:
    row=next(x for x in snapshot['transfers'] if x['mode']==mode and x['state'] in ('UNKNOWN','PENDING'))
    p=call('operations/policy/'+row['id'])
    assert p['state']=='OPEN' and p['steps'][1]['required']==(1 if mode=='hot' else 2) and len(p['remaining'])==2 and 'command' not in p
print('PASS dynamic Policy steps, permitted users, no cross-platform receipt, policy or history')
call('operations/cases/'+alert['id'],{'state':'INVESTIGATING','note':'Demo review'})
assert desk()['cases'][0]['id']==alert['id']
def vote(base,proposal):
    path=base+'/'+proposal['id']+'/decisions'
    body={'digest':proposal['digest'],'decision':'approve'}
    assert call(path,body,checker=1)['state']=='PENDING'
    call(path,body,checker=1,status=409)
    return call(path,body,checker=2)
def apply(kind,target,value):
    path='operations/changes'
    prop=call(path,dict(kind=kind,target=target,value=value,reason='Demo change'))
    assert vote(path,prop)['state']=='APPLIED'
stop=call('operations/stops',dict(scope='NETWORK',target='bitcoin',reason='Stop drill'))
body={'network':'bitcoin','mode':'cold'}
assert call('wallets',body,status=409)['error']=='SCOPE_STOPPED'
apply('RELEASE',stop['id'],'RESUME')
assert not desk()['stops']
wk=uuid.uuid4().hex
w=call('wallets',body,wk)
assert call('operations/receipts/'+wk)['ref']==w['id'] and call('wallets',body,wk)==w
assert any(x['kind']=='wallet' and x['id']==w['id'] for x in desk()['approvals'])
print('PASS scoped stop, release, wallet recovery and replay')
apply('HOT_TARGET','bitcoin','10')
assert any(r.get('target_percent')==10 for r in desk()['liquidity'])
call('freeze',{})
assert desk()['frozen'] and not call('operations/desk',firm='orion')['frozen']
call('operations/changes',dict(kind='BLOCK_CLIENT',target='demo-risk',value='BLOCK',reason='Lockout test'),status=409)
apply('BLOCK_CLIENT','demo-maker','BLOCK')
call('wallets',body,status=403)
unfreeze=call('unfreeze-requests',{})
vote('unfreeze-requests',unfreeze)
assert not desk()['frozen']
apply('RESTORE_CLIENT','demo-maker','RESTORE')
assert call('wallets',body,wk)==w
print('PASS reserve target, platform freeze, maker block, duplicate voter blocked, recovery')
