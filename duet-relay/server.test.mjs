import { test } from 'node:test'
import assert from 'node:assert/strict'
import { makeRelay } from './server.mjs'
import { randomUUID } from 'node:crypto'

const c='a'.repeat(40),d='b'.repeat(40)
async function fixture(t, timeout=1200) {
  const server=makeRelay({connectorToken:c,deviceToken:d,timeout})
  await new Promise(r=>server.listen(0,'127.0.0.1',r))
  t.after(()=>{server.closeAllConnections();server.close()})
  const url='http://127.0.0.1:'+server.address().port
  const post=async(path,packet,token=c,more={})=>{
    const r=await fetch(url+path,{method:'POST',headers:{authorization:'Bearer '+token,'content-type':'application/json',...more},body:JSON.stringify(packet)})
    return {status:r.status,body:await r.json().catch(()=>null)}
  }
  const session=randomUUID()
  const rpc=(method,params={},token=c,headers={})=>post('/mcp',{jsonrpc:'2.0',id:randomUUID(),method,params},token,headers)
  const device=(path,p={})=>post('/device/'+path,{session,...p},d)
  return {rpc,device,post,session}
}
test('separate authentication and origin validation',async t=>{
  const {rpc,post,session}=await fixture(t)
  assert.equal((await rpc('tools/list',{},d)).status,401)
  assert.equal((await post('/device/poll',{session},c)).status,401)
  assert.equal((await rpc('tools/list',{},c,{origin:'https://evil.example'})).status,403)
  assert.equal((await rpc('tools/list',{},'wrong')).status,401)
  assert.throws(()=>makeRelay({connectorToken:c,deviceToken:c}))
})
test('legacy and stateless MCP initialization, tools and argument validation',async t=>{
  const {rpc}=await fixture(t)
  assert.equal((await rpc('initialize',{protocolVersion:'2025-11-25'})).body.result.protocolVersion,'2025-11-25')
  assert.ok((await rpc('server/discover')).body.result.supportedVersions.includes('2026-07-28'))
  const {body}=await rpc('tools/list')
  assert.equal(body.result.tools.length,8)
  assert.equal((await rpc('tools/call',{name:'joyride_tap',arguments:{x:-1,y:1,shot:randomUUID()}})).body.error.code,-32602)
  assert.equal((await rpc('tools/call',{name:'unknown'})).body.error.code,-32602)
  assert.equal((await rpc('tools/call',{name:'joyride_open_app'})).body.result.isError,true)
  assert.equal((await rpc('tools/list',{},c,{'mcp-method':'tools/call'})).body.error.code,-32020)
})
test('one connected device, single delivery, screenshot body and image',async t=>{
  const {rpc,device,post}=await fixture(t)
  await device('poll')
  assert.equal((await post('/device/poll',{session:randomUUID()},d)).status,409)
  const call=rpc('tools/call',{name:'joyride_screenshot'})
  await new Promise(r=>setTimeout(r,80))
  const job=(await device('poll')).body.job
  assert.equal(job.name,'joyride_screenshot')
  assert.equal((await device('poll')).body.job,null)
  assert.equal((await rpc('tools/call',{name:'joyride_open_app'})).body.result.isError,true)
  const result={ok:true,text:'Screenshot ID: '+randomUUID(),image:Buffer.from([255,216,255,217]).toString('base64')}
  assert.equal((await device('result',{id:randomUUID(),result})).status,409)
  assert.equal((await device('result',{id:job.id,result})).status,200)
  const answer=(await call).body.result
  assert.equal(answer.content[1].type,'image')
  assert.equal((await device('result',{id:job.id,result})).status,409)
})
test('expiry and revocation discard undelivered calls without retry',async t=>{
  const {rpc,device}=await fixture(t,220)
  await device('poll')
  const result=await rpc('tools/call',{name:'joyride_open_app'})
  assert.equal(result.body.result.isError,true)
  assert.equal((await device('poll')).body.job,null)
  const pending=rpc('tools/call',{name:'joyride_open_app'})
  await new Promise(r=>setTimeout(r,45))
  await device('end')
  assert.equal((await pending).body.result.isError,true)
  assert.match((await rpc('tools/call',{name:'joyride_status'})).body.result.content[0].text,/offline/)
})

test('display status is opt-in and expires or stops like single-app mode',async t=>{
  const {rpc,device}=await fixture(t)
  const status=async()=> (await rpc('tools/call',{name:'joyride_status'})).body.result.content[0].text
  assert.match(await status(),/offline/)
  await device('poll',{mode:'display'})
  assert.match(await status(),/full-screen mode/)
  assert.match(await status(),/Home/)
  await device('end')
  assert.match(await status(),/offline/)
  await device('poll')
  assert.match(await status(),/selected app/)
})