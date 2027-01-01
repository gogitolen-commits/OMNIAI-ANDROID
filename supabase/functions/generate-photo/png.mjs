// Validate the bounded PNG container before declaring success. Android also decodes pixels.
export function validPng(bytes) {
  if(bytes.length<57 || ![137,80,78,71,13,10,26,10].every((v,i)=>bytes[i]===v)) return false;
  const view=new DataView(bytes.buffer,bytes.byteOffset,bytes.byteLength);
  let pos=8, header=false, pixels=false;
  while(pos+12<=bytes.length){
    const size=view.getUint32(pos);
    if(size>bytes.length-pos-12)return false;
    const type=String.fromCharCode(...bytes.subarray(pos+4,pos+8));
    let crc=0xffffffff;
    for(let i=pos+4;i<pos+8+size;i++){
      crc^=bytes[i];for(let bit=0;bit<8;bit++)crc=(crc>>>1)^((crc&1)?0xedb88320:0);
    }
    if(((crc^0xffffffff)>>>0)!==view.getUint32(pos+8+size))return false;
    if(!header){
      if(type!=="IHDR"||size!==13)return false;
      const w=view.getUint32(pos+8),h=view.getUint32(pos+12);
      if(!w||!h||w>2048||h>2048)return false;
      header=true;
    }else if(type==="IHDR")return false;
    if(type==="IDAT"&&size>0)pixels=true;
    pos+=size+12;
    if(type==="IEND")return size===0&&pixels&&pos===bytes.length;
  }
  return false;
}
