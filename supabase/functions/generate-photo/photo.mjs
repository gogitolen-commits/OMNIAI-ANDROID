import { validPng } from "./png.mjs";
// Photo beta: one bounded image; only approved nature/object subjects.
// Provider remains off until an authorized operator configures a free-plan account.
const MODEL = "@cf/bytedance/stable-diffusion-xl-lightning";
const subjects = {
  "chat": "a domestic cat", "chat noir": "a black domestic cat", "chat blanc": "a white domestic cat",
  "chat roux": "a ginger domestic cat", "chaton": "a kitten", "chien": "a dog", "chiot": "a puppy",
  "oiseau": "a bird", "papillon": "a butterfly", "cheval": "a horse", "lapin": "a rabbit",
  "montagne": "a mountain landscape", "montagnes": "mountain scenery", "plage": "a quiet beach",
  "foret": "a lush forest", "cascade": "a waterfall", "lac": "a tranquil lake", "ocean": "the ocean",
  "coucher de soleil": "a sunset landscape", "fleurs": "a bouquet of flowers", "rose": "a rose flower",
  "jardin": "a flower garden", "maison": "a small house", "voiture": "a parked car",
  "vase": "a ceramic vase", "pomme": "an apple", "fruit": "fresh fruit", "gateau": "a cake",
  "planete": "a planet in space", "galaxie": "a galaxy", "paysage": "a scenic landscape",
  "cat": "a domestic cat", "dog": "a dog", "mountain": "a mountain landscape"
};
const settings = {"": "", "dans un jardin": " in a flower garden", "dans une foret": " in a forest",
  "sur la plage": " on a beach", "sur un canape": " on a sofa", "au coucher du soleil": " at sunset",
  "sur fond blanc": " against a white background", "sous la neige": " in snowy scenery"};
const negatives = {"": "", "flou": "blur", "texte": "text", "filigrane": "watermark", "flou et texte": "blur, text"};
const sizes = {square: [768,768], portrait:[576,768], landscape:[768,576]};
const normalize = s => s.normalize("NFD").replace(/\p{M}/gu,"").toLowerCase().replace(/[’']/g," ").replace(/\s+/g," ").trim();
export function photoPrompt(value) {
  if (typeof value !== "string" || value.length > 600) return null;
  let s = normalize(value).replace(/^(?:de |d |du |des )?/, "").replace(/^(?:un |une |le |la |les )/, "");
  s = s.replace(/[.!?]+$/, "").trim();
  for (const [subject, english] of Object.entries(subjects)) {
    if (s === subject) return english;
    for (const [suffix, setting] of Object.entries(settings)) {
      if (suffix && s === subject + " " + suffix) return english + setting;
    }
  }
  return null;
}
function json(status, data, started) {
  return new Response(JSON.stringify({success:false,available:false,images:[],error:null,provider:null,
    latency_ms:Date.now()-started,...data}), {status,headers:{"Content-Type":"application/json","Cache-Control":"no-store"}});
}
async function boundedBytes(stream, limit) {
  if (!stream) throw new Error("empty");
  const reader = stream.getReader(); let size=0; const chunks=[];
  try {
    while (true) {
      const {done,value} = await reader.read(); if(done) break;
      size+=value.length; if(size>limit) throw new Error("too_large"); chunks.push(value);
    }
  } finally { await reader.cancel().catch(()=>{}); reader.releaseLock(); }
  const all = new Uint8Array(size); let at=0;
  for(const chunk of chunks){all.set(chunk,at);at+=chunk.length;}
  return all;
}
function base64(bytes) {
  let value=""; for(let i=0;i<bytes.length;i+=8192) value+=String.fromCharCode(...bytes.subarray(i,i+8192));
  return btoa(value);
}
export async function handlePhoto(request, env, fetcher=fetch) {
  const started=Date.now();
  const fail=(status,error,available=false)=>json(status,{error,available},started);
  if(request.method!=="POST") return fail(405,"method_not_allowed");
  const authorization=request.headers.get("Authorization")||"";
  if(!/^Bearer [A-Za-z0-9._-]{20,8192}$/.test(authorization)) return fail(401,"authentication_required");
  const supabase=env("SUPABASE_URL"), key=env("SUPABASE_ANON_KEY")||env("SUPABASE_PUBLISHABLE_KEY");
  if(!supabase||!key) return fail(503,"authentication_unavailable");
  let user;
  try {
    const auth=await fetcher(supabase+"/auth/v1/user",{headers:{Authorization:authorization,apikey:key},redirect:"error",signal:AbortSignal.timeout(8000)});
    if(!auth.ok) return fail(401,"authentication_required");
    user=JSON.parse(new TextDecoder().decode(await boundedBytes(auth.body,65_536)));
    if(typeof user.id!=="string"||user.is_anonymous===true||!user.email_confirmed_at) return fail(403,"account_required");
  } catch { return fail(503,"authentication_unavailable"); }
  let body;
  try {body=JSON.parse(new TextDecoder().decode(await boundedBytes(request.body,4096)));}
  catch {return fail(400,"invalid_request");}
  if(!body||typeof body!=="object"||Array.isArray(body)) return fail(400,"invalid_request");
  const account=env("PHOTO_CF_ACCOUNT_ID"), token=env("PHOTO_CF_TOKEN");
  const allowed=(env("PHOTO_ALLOWED_USERS")||"").split(",").map(s=>s.trim()).filter(Boolean);
  const provider=env("PHOTO_CF_MODEL");
  const flux=provider==="flux-1-schnell";
  const configured=(flux||provider==="sdxl-lightning") && env("PHOTO_ENABLED")==="true" && env("PHOTO_FREE_PLAN_CONFIRMED")==="true" &&
    /^[a-f0-9]{32}$/.test(account||"") && !!token && allowed.includes(user.id);
  if(!configured) return json(200,{error:"photo_generation_not_configured"},started);
  if(body.action==="status") return json(200,{success:true,available:true,provider},started);
  if(body.action!== "generate") return fail(400,"invalid_request",true);
  const prompt=photoPrompt(body.prompt);
  if(!prompt) return fail(400,"photo_subject_not_supported",true);
  if(body.negative_prompt!==undefined && typeof body.negative_prompt!=="string") return fail(400,"invalid_request",true);
  const negative=typeof body.negative_prompt==="string" ? normalize(body.negative_prompt) : "";
  if(!Object.hasOwn(negatives,negative)) return fail(400,"negative_prompt_not_supported",true);
  const format=body.format||"square";
  if(typeof format!=="string"||!Object.hasOwn(sizes,format)|| (body.count??1)!==1) return fail(400,"invalid_request",true);
  const seed=body.seed;
  if(seed!==undefined&&(!Number.isInteger(seed)||seed<0||seed>2147483647)) return fail(400,"invalid_seed",true);
  const steps=body.steps??4;
  if(![4,8].includes(steps)) return fail(400,"invalid_steps",true);
  if(flux && format!=="square") return fail(400,"invalid_request",true);
  const [width,height]=sizes[format];
  // No caller-controlled URL, model, credentials, arbitrary instructions, or automatic retry.
  const input={prompt:"Photorealistic nature or still life photograph of "+prompt+", realistic lighting, detailed textures, photographic composition",
    negative_prompt:"people, human figure, nudity, violence, blood, text, watermark, illustration, cartoon, "+negatives[negative],
    width,height,num_steps:steps,...(seed===undefined?{}:{seed})};
  const model=flux?"@cf/black-forest-labs/flux-1-schnell":MODEL;
  const payload=flux?{prompt:input.prompt+". Avoid: "+input.negative_prompt,steps,...(seed===undefined?{}:{seed})}:input;
  try{
    if(request.signal.aborted) return fail(499,"photo_request_canceled",true);
    const response=await fetcher("https://api.cloudflare.com/client/v4/accounts/"+account+"/ai/run/"+model,
      {method:"POST",headers:{Authorization:"Bearer "+token,"Content-Type":"application/json",Accept:flux?"application/json":"image/png"},
        body:JSON.stringify(payload),redirect:"error",signal:AbortSignal.any([request.signal,AbortSignal.timeout(60000)])});
    if(response.status===429||response.status===403) return fail(429,"photo_quota_unavailable",true);
    if(!response.ok) return fail(502,"photo_provider_unavailable",true);
    if(flux) {
      const result=JSON.parse(new TextDecoder().decode(await boundedBytes(response.body,4100000)));
      const data=result?.result?.image;
      if(result.success!==true||typeof data!=="string"||data.length>4000000) return fail(502,"photo_invalid_output",true);
      const binary=atob(data);
      if(binary.length<100||!binary.startsWith("\xff\xd8\xff")||!binary.endsWith("\xff\xd9"))
        return fail(502,"photo_invalid_output",true);
      return json(200,{success:true,available:true,images:[{base64:data,url:null,mime_type:"image/jpeg"}],provider},started);
    }
    if(!(response.headers.get("content-type")||"").startsWith("image/png")) return fail(502,"photo_invalid_output",true);
    const bytes=await boundedBytes(response.body,3_000_000);
    if(!validPng(bytes)) return fail(502,"photo_invalid_output",true);
    const view=new DataView(bytes.buffer);
    if(view.getUint32(16)>2048||view.getUint32(20)>2048||!view.getUint32(16)||!view.getUint32(20)) return fail(502,"photo_invalid_output",true);
    return json(200,{success:true,available:true,images:[{base64:base64(bytes),url:null,mime_type:"image/png"}],provider:"sdxl-lightning"},started);
  }catch{return request.signal.aborted ? fail(499,"photo_request_canceled",true) : fail(502,"photo_provider_unavailable",true);}
}
