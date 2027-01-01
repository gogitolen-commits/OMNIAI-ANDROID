const modes = ["text_video", "image_video", "video_edit", "image_edit", "photo"];
const reply = (body, status=200) => Response.json(body,{status,headers:{"Cache-Control":"no-store"}});
const fail = (error,status=400) => reply({error},status);

async function read(body, limit) {
  const reader=body.getReader(), decoder=new TextDecoder();
  let text="";
  try {
    while(true) {
      const {value,done}=await reader.read();
      if(done) return JSON.parse(text+decoder.decode());
      if((limit-=value.length)<0) throw Error("size");
      text+=decoder.decode(value,{stream:true});
    }
  } finally { await reader.cancel().catch(()=>{}); }
}

export async function handle(req, env, send) {
  if(req.method!=="POST") return fail("method",405);
  const authorization=req.headers.get("authorization")||"";
  if(!/^Bearer [a-z0-9._-]{20,8192}$/i.test(authorization)) return fail("auth",401);
  try {
    const auth=await send(env("SUPABASE_URL")+"/auth/v1/user",{
      headers:{authorization,apikey:env("SUPABASE_ANON_KEY")},redirect:"error",signal:AbortSignal.timeout(8000)});
    if(!auth.ok) return fail("auth",401);
    const user=await read(auth.body,65536);
    if(!user.id || !user.email_confirmed_at || user.is_anonymous) return fail("account",403);
    if(env("MEDIA_FREE_ONLY")!=="true" || !(env("MEDIA_ALLOWED_USERS")||"").split(",").map(x=>x.trim()).includes(user.id))
      return fail("not_configured",200);
    let data;
    try { data=await read(req.body,4050000); } catch { return fail("invalid"); }
    const {action,mode,id,prompt,source}=data||{};
    if(!modes.includes(mode)||!["status","start","poll","cancel"].includes(action)) return fail("invalid");
    // Each task can be pinned to a different trusted server. Never use a client-supplied URL.
    const prefix=env("MEDIA_"+mode.toUpperCase()+"_PROVIDER")||"PRIMARY";
    if(!/^[A-Z0-9_]{1,24}$/.test(prefix)) return fail("not_configured",200);
    const url=env("MEDIA_"+prefix+"_URL"), token=env("MEDIA_"+prefix+"_TOKEN");
    if(!/^https:\/\/[a-z0-9.-]+(:[0-9]+)?$/i.test(url||"") || !token || token.length<32) return fail("not_configured",200);
    const input={action,mode,owner:user.id};
    if(action==="start") {
      if(typeof prompt!=="string" || !prompt.trim() || prompt.length>600) return fail("prompt");
      input.prompt=prompt.trim();
      if(["image_video","video_edit","image_edit"].includes(mode)) {
        if(typeof source!=="string" || !source.length || source.length>4000000) return fail("source");
        input.source=source;
      }
    } else if(action!=="status") {
      if(typeof id!=="string"||!/^[a-f0-9]{32}$/.test(id)) return fail("id");
      input.id=id;
    }
    const res=await send(url+"/media",{method:"POST",headers:{"Content-Type":"application/json",Authorization:"Bearer "+token},
      body:JSON.stringify(input),redirect:"error",signal:AbortSignal.timeout(15000)});
    if(!res.ok) return fail(res.status===429?"busy":"unavailable",200);
    const result=await read(res.body,7200000);
    if(action==="status") return reply({available:result.available===true});
    if(action==="start" && /^[a-f0-9]{32}$/.test(result.id)) return reply({id:result.id});
    if(action==="cancel") return reply({canceled:result.canceled===true});
    if(action!=="poll") return fail("invalid_output",200);
    if(["queued","running","failed","expired"].includes(result.state)) return reply({state:result.state});
    const mime=["photo","image_edit"].includes(mode)?"image/png":"video/mp4";
    if(result.state!=="ready"||result.mime!==mime||typeof result.data!=="string"||!result.data.length)
      return fail("invalid_output",200);
    return reply({state:"ready",mime,data:result.data});
  } catch {return fail("unavailable",200);}
}
