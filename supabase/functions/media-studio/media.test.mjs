import test from "node:test";
import assert from "node:assert/strict";
import {handle} from "./media.mjs";
const config={MEDIA_FREE_ONLY:"true",MEDIA_ALLOWED_USERS:"owner",MEDIA_PRIMARY_TOKEN:"x".repeat(32),MEDIA_PRIMARY_URL:"https://worker.test",SUPABASE_URL:"https://test.supabase.co"};
async function call(data,env=config,reply={},auth=true) {
  const calls=[];
  const res=await handle(new Request("https://test",{method:"POST",body:JSON.stringify(data),
    headers:auth?{Authorization:"Bearer "+"a".repeat(40)}:{}}),k=>env[k],async(url,options)=>{
    if(url.endsWith("/user")) return Response.json({id:"owner",email_confirmed_at:"yes"});
    calls.push([url,JSON.parse(options.body)]);
    return Response.json(reply);
  });
  return [await res.json(),calls];
}
test("no inference without consented server configuration or valid request",async()=>{
  for(const env of [{...config,MEDIA_FREE_ONLY:"false"},{...config,MEDIA_ALLOWED_USERS:"other"},{}])
    assert.equal((await call({action:"status",mode:"photo"},env))[1].length,0);
  assert.equal((await call({},config,{},false))[0].error,"auth");
  assert.equal((await call({action:"start",mode:"image_video",prompt:"a"}))[0].error,"source");
});
test("fixed route, authenticated ownership and no source leakage",async()=>{
  const [result,calls]=await call({action:"start",mode:"text_video",prompt:"forest",url:"https://evil.test",owner:"other",source:"private"},config,{id:"b".repeat(32)});
  assert.equal(result.id.length,32);
  assert.deepEqual(calls,[["https://worker.test/media",{action:"start",mode:"text_video",owner:"owner",prompt:"forest"}]]);
});
test("wrong media type fails closed",async()=>{
  const [result]=await call({action:"poll",mode:"video_edit",id:"a".repeat(32)},config,{state:"ready",mime:"image/png",data:"abc"});
  assert.equal(result.error,"invalid_output");
});
