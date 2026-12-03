export const $ = selector => document.querySelector(selector);
export const show = (element, visible=true) => element.classList.toggle('d-none',!visible);
export const money = value => value==null?'Chưa có giá':new Intl.NumberFormat('vi-VN',{style:'currency',currency:'VND',maximumFractionDigits:0}).format(value);
export function el(tag,attrs={},...children) {
  const node=document.createElement(tag);
  for(const [key,value] of Object.entries(attrs)) {
    if(key==='class')node.className=value;
    else if(key.startsWith('on'))node.addEventListener(key.slice(2),value);
    else if(['disabled','checked','required','selected'].includes(key))node[key]=Boolean(value);
    else if(value!=null)node.setAttribute(key,String(value));
  }
  node.append(...children.flat().filter(c=>c!=null));return node;
}
export function box(target,title,detail='',error=false,loading=false) {
  target.replaceChildren(el('div',{class:`state-box ${error?'error-box':''}`},el('strong',{},loading?el('span',{class:'loading-indicator','aria-hidden':'true'}):null,title),el('span',{},detail)));
}
export function safeLink(url,label) {
  try {const u=new URL(url);if(['https:','http:'].includes(u.protocol) && !u.username && !u.password)return el('a',{href:u.href,target:'_blank',rel:'noopener noreferrer'},label);}
  catch { /* untrusted source is shown as text, never executed */ }
  return el('span',{},label);
}
export function licensedImage(url) {return typeof url==='string' && /^\/catalog\/licensed\/[a-f0-9]{64}\.(jpg|png)$/.test(url);}
export function placeholder(category='Computer') {
  // A neutral UI symbol, never presented as a product photograph.
  const node=el('div',{class:'placeholder-media'});
  const drawings={
    Computer:'<rect x="44" y="25" width="232" height="146" rx="10" fill="#273e44"/><rect x="53" y="35" width="214" height="125" rx="3" fill="#c9e3d7"/><path d="M53 160L170 35h97v125z" fill="#a1c2b3"/><path d="M44 171h232l28 24H16z" fill="#a7b3b0"/><path d="M16 195h288l-12 8H28z" fill="#728782"/>',
    Smartphone:'<rect x="107" y="10" width="106" height="194" rx="19" fill="#263c40"/><rect x="114" y="17" width="92" height="180" rx="14" fill="#bfd9cd"/><path d="M114 161L206 58v125q0 14-14 14h-64q-14 0-14-14z" fill="#8daf9c"/><rect x="143" y="22" width="34" height="6" rx="3" fill="#263c40"/>',
    Peripheral:'<rect x="34" y="24" width="252" height="150" rx="8" fill="#293f43"/><rect x="43" y="33" width="234" height="131" fill="#c3ddd1"/><path d="M43 164L190 33h87v131z" fill="#95b5a5"/><path d="M150 174h20v24h35v6h-90v-6h35z" fill="#6a827b"/>',
    MobileAccessory:'<rect x="106" y="11" width="108" height="193" rx="22" fill="#92b6a1"/><rect x="116" y="21" width="88" height="172" rx="15" fill="#c9e0d3"/><rect x="122" y="28" width="42" height="43" rx="10" fill="#789e87"/><circle cx="133" cy="40" r="6" fill="#dceae1"/><circle cx="151" cy="59" r="6" fill="#dceae1"/>'
  };
  node.innerHTML='<svg viewBox="0 0 320 220" fill="none" aria-hidden="true">'+(drawings[category]||drawings.Peripheral)+'</svg>';
  node.append(el('small',{},'Hình minh họa'));return node;
}
export function photo(url,alt,cls='') {
  if(!licensedImage(url))return placeholder();
  const image=el('img',{src:url,alt,class:cls,loading:'lazy'});
  image.addEventListener('error',()=>image.replaceWith(placeholder()),{once:true});return image;
}
export function credit(info) {
	if(info.license==='SOURCE-REFERENCE')
		return el('div',{class:'credit mt-2'},info.attribution || 'Nguồn ảnh',' · ',safeLink(info.sourceUrl,'Nguồn ảnh'));
  return el('div',{class:'credit mt-2'},info.attribution || 'Nguồn ảnh', ' · ',safeLink(info.sourceUrl,'Nguồn'), ' · ',safeLink(info.licenseUrl,info.license || 'Giấy phép'));
}
export function verification(known,verified) {
  return el('span',{class:`verification ${!known?'unknown':verified===true?'verified':'unverified'}`},!known?'Chưa rõ':verified===true?'Đã xác minh':'Có thông tin');
}
export function notice(message,error=false) {
  $('#notificationText').textContent=message;$('#notification').classList.toggle('error',error);show($('#notification'));
}
export const button=(text,fn,cls='btn btn-dark')=>el('button',{type:'button',class:cls,onclick:fn},text);
