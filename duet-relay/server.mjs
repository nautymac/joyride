import { createServer } from 'node:http'
import { randomUUID, timingSafeEqual } from 'node:crypto'
import { pathToFileURL } from 'node:url'

const info = {name:'Joyride Duet', version:'0.1.0'}
const versions = ['2026-07-28','2025-11-25','2025-06-18','2025-03-26']
const guidance = 'Use only when the owner explicitly starts a phone session. Full-display mode can navigate between safe foreground apps after explicit Android screen-sharing approval; single-app mode only permits the selected app. After every action take a fresh screenshot. Never send a message, make purchases, enter credentials, or approve a consequential action; ask the owner to perform it. Stop when done. Never retry an uncertain action.'
const noArgs = {type:'object', properties:{}, additionalProperties:false}
const shot = {type:'string', minLength:36,maxLength:36,description:'Single-use ID from the last screenshot'}
const coord = {type:'integer',minimum:0,maximum:4095}
const schema = (p,r=Object.keys(p)) => ({type:'object',properties:p,required:r,additionalProperties:false})
const tools = [
  ['joyride_status','Check whether the owner started a Duet session',noArgs],
  ['joyride_open_app','In full-display mode go to the Home screen; in single-app mode open the owner-selected app',noArgs],
  ['joyride_screenshot','Read the verified safe foreground app screen. Image coordinates are relative to this screenshot.',noArgs],
  ['joyride_tap','Tap coordinates in the last screenshot. Never tap a sensitive or consequential control.',schema({shot,x:coord,y:coord})],
  ['joyride_swipe','Swipe within the last screenshot',schema({shot,x:coord,y:coord,to_x:coord,to_y:coord})],
  ['joyride_type','Type ordinary text into an already focused non-password field',schema({shot,text:{type:'string',minLength:1,maxLength:500}})],
  ['joyride_back','Go back from the verified safe foreground app using the last screenshot',schema({shot})],
  ['joyride_stop','End the authorized session now',noArgs]
].map(([name,description,inputSchema]) => ({name,description,inputSchema}))
const known = new Map(tools.map(t=>[t.name,t]))
const success = (text) => ({content:[{type:'text',text}]})
const fail = text => ({...success(text),isError:true})
const idOk = s => typeof s==='string' && /^[a-f0-9-]{36}$/.test(s)
const tokenOk = s => typeof s==='string' && /^[a-zA-Z0-9_-]{32,128}$/.test(s)

function checkToken(actual,expected){
  const a=Buffer.from(typeof actual==='string'?actual:'')
  const b=Buffer.from(expected)
  return a.length===b.length && timingSafeEqual(a,b)
}
function validArgs(tool,args) {
  if (!args || Array.isArray(args) || typeof args!=='object') return false
  const props=tool.inputSchema.properties
  const keys=Object.keys(args)
  if(keys.length!==Object.keys(props).length) return false
  return keys.every(k=>{
    const p=props[k],v=args[k]
    if (!p) return false
    if(p.type==='integer') return Number.isInteger(v)&&v>=p.minimum&&v<=p.maximum
    return typeof v==='string'&&v.length>=p.minLength&&v.length<=p.maxLength&&(k!=='shot'||idOk(v))
  })
}
function send(res,status,body){
  if(res.destroyed || res.writableEnded) return
  res.writeHead(status,{'Content-Type':'application/json','Cache-Control':'no-store','X-Content-Type-Options':'nosniff'})
  res.end(body==null?'':JSON.stringify(body))
}
async function body(req,cap){
  const chunks=[];let len=0
  for await(const c of req){len+=c.length;if(len>cap)throw Error('body too large');chunks.push(c)}
  return JSON.parse(Buffer.concat(chunks).toString('utf8'))
}

// Single-owner, single-device relay. No actions are retried or kept on disk.
export function makeRelay({connectorToken,deviceToken,allowedOrigins=[],timeout=12000}){
  if(!tokenOk(connectorToken)||!tokenOk(deviceToken)||connectorToken===deviceToken)
    throw Error('Use two different, random tokens, at least 32 URL-safe characters each.')
  let active=null, pending=null
  const isOnline=()=>active&&Date.now()-active.last<4500
  const finish=result=>{if(!pending)return;const p=pending;pending=null;clearTimeout(p.timer);p.resolve(result)}
  return createServer(async(req,res)=>{
    try {
      const origin=req.headers.origin
      if(origin && !allowedOrigins.includes(origin))return send(res,403,{error:'Origin not allowed'})
      const path=req.url
      const isMcp=path==='/mcp'
      const isDevice=['/device/poll','/device/result','/device/end'].includes(path)
      if(!isMcp&&!isDevice)return send(res,404,{error:'not found'})
      const supplied=isMcp?(req.headers['x-joyride-connector']||req.headers.authorization?.replace(/^Bearer /i,'')):
          req.headers.authorization?.replace(/^Bearer /i,'')
      if(!checkToken(supplied,isMcp?connectorToken:deviceToken))
        return send(res,401,{error:'Unauthorized'})
      if(req.method!=='POST')return send(res,405,{error:'POST only'})
      const packet=await body(req,path==='/device/result'?2_000_000:20_000)
      if(isDevice){
        if(!idOk(packet.session))return send(res,400,{error:'Invalid session'})
        if(path==='/device/poll'){
          if(isOnline()&&active.session!==packet.session)return send(res,409,{error:'Another session is active'})
          if(active?.session!==packet.session)finish(fail('Session changed. Start over from a new screenshot.'))
          active={session:packet.session,last:Date.now(),mode:packet.mode==="display"?"display":"app"}
          if(pending&&!pending.sent&&pending.session===packet.session){
            pending.sent=true
            return send(res,200,{job:{id:pending.id,name:pending.name,args:pending.args,deadline:pending.deadline}})
          }
          return send(res,200,{job:null})
        }
        if(active?.session!==packet.session)return send(res,409,{error:'Session inactive'})
        if(path==='/device/end'){
          active=null;finish(fail('Owner ended the session.'));return send(res,200,{ok:true})
        }
        if(!pending||!pending.sent||pending.session!==packet.session||pending.id!==packet.id)
          return send(res,409,{error:'Unknown or expired job'})
        const r=packet.result
        if(!r||typeof r.ok!=='boolean'||typeof r.text!=='string'||r.text.length>2000)
          return send(res,400,{error:'Invalid result'})
        const result=r.ok?success(r.text):fail(r.text)
        if(r.ok&&pending.name==='joyride_screenshot'){
          if(typeof r.image!=='string'||r.image.length>1_500_000||!r.image.match(/^[A-Za-z0-9+/]+={0,2}$/)){
            finish(fail('Invalid screenshot'));return send(res,400,{error:'Invalid screenshot'})
          }
          result.content.push({type:'image',mimeType:'image/jpeg',data:r.image})
        }
        finish(result)
        return send(res,200,{ok:true})
      }
      if(!packet||packet.jsonrpc!=='2.0'||typeof packet.method!=='string'||Array.isArray(packet))
        return send(res,400,{jsonrpc:'2.0',id:null,error:{code:-32600,message:'Invalid request'}})
      if(packet.id===undefined)return send(res,202)
      const modern=packet.method==='server/discover'||packet.params?._meta?.['io.modelcontextprotocol/protocolVersion']==='2026-07-28'
      const reply=result=>send(res,200,{jsonrpc:'2.0',id:packet.id,result:modern?
        {...result,...(packet.method==='tools/call'?{resultType:'complete'}:{}),_meta:{'io.modelcontextprotocol/serverInfo':info}}:result})
      const error=(code,message)=>send(res,200,{jsonrpc:'2.0',id:packet.id,error:{code,message}})
      if(req.headers['mcp-method']&&req.headers['mcp-method']!==packet.method)return error(-32020,'Method header mismatch')
      switch(packet.method){
        case 'server/discover':return reply({supportedVersions:versions,capabilities:{tools:{}},instructions:guidance,ttlMs:0,cacheScope:'private'})
        case 'initialize':return reply({protocolVersion:versions.includes(packet.params?.protocolVersion)?packet.params.protocolVersion:'2025-11-25',capabilities:{tools:{}},serverInfo:info,instructions:guidance})
        case 'ping':return reply({})
        case 'tools/list':return reply(modern?{tools,ttlMs:0,cacheScope:'private'}:{tools})
        case 'tools/call':{
          const {name,arguments:args={}}=packet.params??{}
          if(req.headers['mcp-name']&&req.headers['mcp-name']!==name)return error(-32020,'Tool header mismatch')
          const tool=known.get(name)
          if(!tool||!validArgs(tool,args))return error(-32602,'Unknown tool or invalid arguments')
          if(name==='joyride_status')return reply(success(isOnline()?(active.mode==='display'?'Phone session ready (full-screen mode). Use joyride_open_app to go Home if needed, then screenshot and navigate.':'Phone session ready. Open selected app then screenshot.'):'Phone offline or not armed by owner.'))
          if(!isOnline())return reply(fail('Phone session offline. Ask owner to start Duet mode.'))
          if(pending)return reply(fail('Another action is in progress. Do not retry until status is known.'))
          const result=await new Promise(resolve=>{
            const id=randomUUID(),deadline=Date.now()+timeout
            pending={id,session:active.session,name,args,deadline,sent:false,resolve,
              timer:setTimeout(()=>finish(fail('Action expired; outcome uncertain if delivered. Inspect a fresh screenshot, do not retry blindly.')),timeout)}
            res.once('close',()=>{if(pending?.id===id)finish(fail('Client disconnected.'))})
          })
          return reply(modern?{...result,resultType:'complete'}:result)
        }
        default:return error(-32601,'Method not found')
      }
    } catch {return send(res,400,{error:'Invalid request'})}
  })
}
if(process.argv[1]&&import.meta.url===pathToFileURL(process.argv[1]).href){
  const relay=makeRelay({connectorToken:process.env.JOYRIDE_CONNECTOR_TOKEN,deviceToken:process.env.JOYRIDE_DEVICE_TOKEN,
    allowedOrigins:(process.env.JOYRIDE_ALLOWED_ORIGINS||'').split(',').filter(Boolean)})
  relay.listen(Number(process.env.PORT||8787),process.env.HOST||'127.0.0.1',()=>console.log('Joyride Duet relay listening; require TLS reverse proxy.'))
}
