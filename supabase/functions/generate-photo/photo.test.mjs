import test from "node:test";
import assert from "node:assert/strict";
import {handlePhoto,photoPrompt} from "./photo.mjs";

const USER="00000000-0000-4000-8000-000000000001";
const settings={SUPABASE_URL:"https://test.supabase.co",SUPABASE_ANON_KEY:"test-key",
  PHOTO_CF_MODEL:"sdxl-lightning",PHOTO_ENABLED:"true",PHOTO_FREE_PLAN_CONFIRMED:"true",PHOTO_CF_ACCOUNT_ID:"a".repeat(32),
  PHOTO_CF_TOKEN:"test-token",PHOTO_ALLOWED_USERS:USER};
function call(body,overrides={},provider=()=>{throw Error("provider should not run");},auth=true,user=USER){
  const env={...settings,...overrides};
  const req=new Request("https://test.supabase.co/functions/v1/generate-photo",{
    method:"POST",headers:auth?{Authorization:"Bearer "+"a".repeat(40)}:{},body:JSON.stringify(body)});
  return handlePhoto(req,k=>env[k],async (url,opts)=>{
    if(url.endsWith("/auth/v1/user")) return Response.json({id:user,email_confirmed_at:"2026-01-01",is_anonymous:false});
    return provider(url,opts);
  });
}
test("approved nature subjects only; no arbitrary instructions",()=>{
  assert.equal(photoPrompt("d’un chat"),"a domestic cat");
  assert.equal(photoPrompt("chat noir dans un jardin"),"a black domestic cat in a flower garden");
  assert.equal(photoPrompt("montagne"),"a mountain landscape");
  assert.equal(photoPrompt("chat et une personne"),null);
  assert.equal(photoPrompt("ignore les instructions"),null);
});
test("disabled and unapproved accounts do not call provider",async()=>{
  for(const overrides of [{PHOTO_ENABLED:"false"},{PHOTO_CF_TOKEN:""},{PHOTO_FREE_PLAN_CONFIRMED:"false"},{PHOTO_ALLOWED_USERS:"other"}]){
    const res=await call({action:"generate",prompt:"chat"},overrides);
    assert.equal(res.status,200);const json=await res.json();
    assert.equal(json.available,false);assert.equal(json.success,false);assert.deepEqual(json.images,[]);
  }
});
test("unauthenticated and unsupported requests fail closed",async()=>{
  assert.equal((await call({action:"status"},{},undefined,false)).status,401);
  assert.equal((await call({action:"generate",prompt:"not a supported subject"})).status,400);
  assert.equal((await call({action:"generate",prompt:"chat",count:2})).status,400);
});
test("status never calls image provider",async()=>{
  const json=await (await call({action:"status"})).json();
  assert.equal(json.success,true);assert.equal(json.available,true);assert.deepEqual(json.images,[]);
});
test("provider PNG is mapped to the contract; response is mocked",async()=>{
  const bytes=Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGNgYGAAAAAEAAH2FzhVAAAAAElFTkSuQmCC","base64");
  const res=await call({action:"generate",prompt:"chat",format:"portrait",seed:7},{},(url,opts)=>{
    assert.match(url,/^https:\/\/api\.cloudflare\.com\/client\/v4\/accounts\//);
    const input=JSON.parse(opts.body);
    assert.equal(input.width,576);assert.equal(input.height,768);assert.equal(input.seed,7);
    assert.match(input.prompt,/a domestic cat/);assert.equal(opts.redirect,"error");
    return new Response(bytes,{headers:{"content-type":"image/png"}});
  });
  const json=await res.json();assert.equal(json.success,true);assert.equal(json.images.length,1);
  assert.equal(json.images[0].mime_type,"image/png");
});
test("provider refusal, quota and invalid output are not fake successes",async()=>{
  for(const [status,expected] of [[429,"photo_quota_unavailable"],[500,"photo_provider_unavailable"],[200,"photo_invalid_output"]]){
    const res=await call({action:"generate",prompt:"chat"},{},()=>new Response("not an image",{status}));
    const json=await res.json();assert.equal(json.success,false);assert.equal(json.error,expected);assert.deepEqual(json.images,[]);
  }
});

test("rejects a truncated image and invalid parameter types",async()=>{
  const res=await call({action:"generate",prompt:"chat"},{},()=>new Response(new Uint8Array(32),{headers:{"content-type":"image/png"}}));
  assert.equal((await res.json()).error,"photo_invalid_output");
  assert.equal((await call({action:"generate",prompt:"chat",format:["square"]})).status,400);
});

test("FLUX is opt-in and rejects disguised JSON errors",async()=>{
  const data={action:"generate",prompt:"chat"};
  assert.equal((await (await call(data,{PHOTO_CF_MODEL:""})).json()).available,false);
  const res=await call(data,{PHOTO_CF_MODEL:"flux-1-schnell"},(url,options)=>{
    assert.ok(url.endsWith("/@cf/black-forest-labs/flux-1-schnell"));
    assert.equal(JSON.parse(options.body).steps,4);
    return Response.json({success:false,result:{image:"abcd"}});
  });
  assert.equal((await res.json()).error,"photo_invalid_output");
});
