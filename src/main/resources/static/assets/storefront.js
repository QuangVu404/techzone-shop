import {categoryName,specLabel,specUnit,customerSpecs,highlights,generalInformation} from './catalog-presentation.js';
import {request,loadConfiguration,configuration,authenticated,connect,disconnect,identity,identityScope,setSubjectScope,setTokenRefresher} from './api.js';
import {$,show,money,el,box,safeLink,photo,placeholder,credit,notice,button} from './ui.js';

const state={page:0,size:12,mode:'text',retrieval:'text',selected:new Map(),lastCount:0,total:null,image:null,preview:null,searchSeq:0,cart:null,order:null,pending:null,scope:null,personalization:null,authEpoch:0};
let searchAbort, orderTimer, recorder, stream, recordTimer, voiceAbort, voiceSequence=0, detailSequence=0, orderReadSequence=0;
let cartQueue=Promise.resolve(), cartQueueIdentity;
let sso;
// Serialize reads and mutations for one identity. A new identity never waits on an old owner's response.
function cartOperation(task) {
  const epoch=identity();
  if(epoch!==cartQueueIdentity) {cartQueue=Promise.resolve();cartQueueIdentity=epoch;}
  const operation=cartQueue.catch(()=>{}).then(()=>epoch===identity()?task(epoch):undefined);
  cartQueue=operation.catch(()=>{});return operation;
}
const modal=id=>bootstrap.Modal.getOrCreateInstance($(id));
const activeDialogs=new Set();
for(const id of ['#authModal','#productModal','#compareModal']) {
  const element=$(id);
  element.addEventListener('show.bs.modal',()=>activeDialogs.add(id));
  element.addEventListener('hidden.bs.modal',()=>activeDialogs.delete(id));
  element.addEventListener('click',event=>{
    if(event.target.closest('[data-bs-dismiss="modal"]'))closeDialog(id);
  });
}
function closeDialog(id) {
  if(!activeDialogs.has(id))return;
  const element=$(id),close=()=>modal(id).hide();
  // Bootstrap ignores hide during show/backdrop transitions. Complete it once shown.
  element.addEventListener('shown.bs.modal',close,{once:true});
  element.addEventListener('hidden.bs.modal',()=>element.removeEventListener('shown.bs.modal',close),{once:true});
  close();
}
function closeAuthDialog() {closeDialog('#authModal');}
const pendingStorage='techzone.checkout.v1';
const orderLabels={PENDING:'Đang xử lý',PENDING_PAYMENT:'Đang chờ thanh toán',PENDING_REVIEW:'Đang đối soát',CONFIRMED:'Đã xác nhận',FULFILLING:'Đang giao hàng',COMPLETED:'Đã hoàn tất',CANCELLED:'Đã hủy'};
const paymentLabels={CARD:'Thẻ',BANK_TRANSFER:'Chuyển khoản ngân hàng',E_WALLET:'Ví điện tử'};
function ensureAuth() {if(authenticated())return true;notice('Kết nối tài khoản để sử dụng giỏ hàng và checkout.');modal('#authModal').show();return false;}
function setMode(mode) {
  state.mode=mode;
  for(const value of ['text','voice','image']) {const b=$(`#${value}Mode`);b.classList.toggle('active',value===mode);b.setAttribute('aria-pressed',String(value===mode));}
  show($('#voicePanel'),mode==='voice');show($('#imagePanel'),mode==='image');
  if(mode!=='voice')cancelVoice();
  if(mode==='text') {state.retrieval='text';$('#query').focus();}
}
function filters(includeQuery=true) {
  const p=new URLSearchParams();
  if(includeQuery && $('#query').value.trim())p.set('query',$('#query').value.trim());
  for(const key of ['category','brand','minPrice','maxPrice','ramMin','storageMin'])if($(`#${key}`).value.trim())p.set(key,$(`#${key}`).value.trim());
  for(const value of $('#spec').value.split('\n').map(v=>v.trim()).filter(Boolean))p.append('spec',value);
  if($('#inStock').checked)p.set('inStock','true');
  p.set('sort',$('#sort').value);p.set('page',state.page);p.set('size',state.size);return p;
}
function syncClearSearch() {
  show($('#clearSearch'),Boolean($('#query').value.trim()));
}
function restoreStateFromUrl() {
  const params=new URLSearchParams(location.search);
  if(params.has('query'))$('#query').value=params.get('query')||'';
  syncClearSearch();
  for(const key of ['category','brand','minPrice','maxPrice','ramMin','storageMin']) {
    if(params.has(key))$(`#${key}`).value=params.get(key)||'';
  }
  const specs=params.getAll('spec').map(v=>v.trim()).filter(Boolean);
  if(specs.length)$('#spec').value=specs.join('\n');
  if(params.get('inStock')==='true')$('#inStock').checked=true;
  const sort=params.get('sort');
  if(sort && [...$('#sort').options].some(o=>o.value===sort))$('#sort').value=sort;
  const rawPage=Number.parseInt(params.get('page')||'1',10);
  state.page=Number.isFinite(rawPage) && rawPage>=1?rawPage-1:0;
}
function syncUrlFromState() {
  if(state.retrieval==='image')return;
  const params=new URLSearchParams();
  if($('#query').value.trim())params.set('query',$('#query').value.trim());
  for(const key of ['category','brand','minPrice','maxPrice','ramMin','storageMin']) {
    if($(`#${key}`).value.trim())params.set(key,$(`#${key}`).value.trim());
  }
  for(const value of $('#spec').value.split('\n').map(v=>v.trim()).filter(Boolean))params.append('spec',value);
  if($('#inStock').checked)params.set('inStock','true');
  if($('#sort').value && $('#sort').value!=='relevance')params.set('sort',$('#sort').value);
  if(state.page>0)params.set('page',String(state.page+1));
  const qs=params.toString();
  const target=location.pathname+(qs?`?${qs}`:'')+location.hash;
  if(target!==location.pathname+location.search+location.hash)history.replaceState(null,'',target);
}
async function search(reset=false) {
  if(!$('#filterForm').reportValidity())return;
  if(reset)state.page=0;
  if(state.retrieval==='image' && !state.image) {notice('Chọn ảnh trước khi tìm.',true);return;}
  syncUrlFromState();
  const seq=++state.searchSeq;searchAbort?.abort();searchAbort=new AbortController();
  $('#catalog').replaceChildren();show($('#pagination'),false);
  $('#resultsTitle').textContent=state.retrieval==='image'?'Sản phẩm tương tự':'Khám phá thiết bị';
  box($('#status'),'Đang tìm sản phẩm…','Đang đọc danh mục hiện hành.',false,true);
  $('#catalog').setAttribute('aria-busy','true');
  try {
    let data;
    if(state.retrieval==='image') {
      const body=new FormData();body.append('image',state.image,state.image.name || 'query.jpg');
      data=await request(`/api/products/search/image?${filters(false)}`,{method:'POST',body,signal:searchAbort.signal});
    } else data=await request(`/api/products?${filters()}`,{signal:searchAbort.signal});
    if(seq!==state.searchSeq)return;
    state.lastCount=data.items.length;state.total=data.total;
    $('#status').replaceChildren();
    if(!data.items.length) {
      box($('#status'),'Chưa có sản phẩm phù hợp',state.retrieval==='image'?'Ảnh hợp lệ nhưng không có sản phẩm đạt ngưỡng và bộ lọc. Thử ảnh khác hoặc tìm bằng văn bản.':'Thử từ khóa khác hoặc điều chỉnh bộ lọc.');
      if(state.retrieval!=='image' && ($('#query').value.trim() || [...new FormData($('#filterForm')).values()].some(v=>String(v).trim()))) {
        const resetBtn=button('Đặt lại tìm kiếm & xem tất cả',()=>{$('#query').value='';syncClearSearch();$('#filterForm').reset();state.retrieval='text';search(true);},'btn btn-outline-dark btn-sm mt-3');
        $('#status').querySelector('.state-box')?.append(el('div',{},resetBtn));
      }
    }
    const details=new Map();
    for(const item of data.items) {
      const group=state.retrieval==='image';
      const wrapper=el('div',{class:'col-6 col-xl-4'}), card=productCard(group?item.variants[0]:item,group?item:null);
      wrapper.append(card);$('#catalog').append(wrapper);
      const variant=group?item.variants[0]:item;
      if(!group) {
        const id=variant.product.productId;
        if(!details.has(id))details.set(id,request(`/api/products/${id}`));
        details.get(id).then(d=>{if(seq===state.searchSeq && card.isConnected)hydrateCard(card,variant,d);}).catch(()=>{if(card.isConnected)card.querySelector('.availability').textContent='Tồn: chưa đọc được';});
      }
    }
    renderPagination(data);
  } catch(error) {if(seq===state.searchSeq)box($('#status'),'Không thể tìm sản phẩm',error.message,true);}
  finally {if(seq===state.searchSeq)$('#catalog').setAttribute('aria-busy','false');}
}
function goToPage(page) {
  if(page<0 || page===state.page)return;
  state.page=page;
  search();
  $('#resultsTitle')?.scrollIntoView({behavior:'smooth',block:'start'});
}
function renderPagination(data) {
  const current=state.page, total=data.total;
  const hasNext=total==null?data.items.length>=state.size:(current+1)*state.size<total;
  const totalPages=total==null?null:Math.max(1,Math.ceil(total/state.size));
  $('#pageLabel').textContent=String(current+1);
  $('#previousPage').disabled=current===0;
  $('#nextPage').disabled=!hasNext;
  $('#pageSummary').textContent=totalPages!=null?`Trang ${current+1} / ${totalPages} · ${total} sản phẩm`:`Trang ${current+1}${hasNext?' · còn thêm kết quả':''}`;
  const container=$('#pageNumbers');
  container.replaceChildren();
  const maxShown=totalPages!=null?totalPages:current+1;
  const pages=[];
  if(totalPages==null) {
    const start=Math.max(0,current-3);
    if(start>0)pages.push(0,-1);
    for(let p=start;p<maxShown;p++)pages.push(p);
    if(hasNext)pages.push(-1);
  } else if(totalPages<=7) {
    for(let p=0;p<totalPages;p++)pages.push(p);
  } else {
    const set=new Set([0,totalPages-1]);
    for(let p=Math.max(0,current-2);p<=Math.min(totalPages-1,current+2);p++)set.add(p);
    const sorted=[...set].sort((a,b)=>a-b);
    for(let i=0;i<sorted.length;i++) {
      if(i>0 && sorted[i]-sorted[i-1]>1)pages.push(-1);
      pages.push(sorted[i]);
    }
  }
  for(const p of pages) {
    if(p===-1) {container.append(el('span',{class:'page-ellipsis','aria-hidden':'true'},'…'));continue;}
    const btn=el('button',{type:'button',class:p===current?'btn page-num active':'btn page-num',onclick:()=>goToPage(p)},String(p+1));
    if(p===current)btn.setAttribute('aria-current','page');
    container.append(btn);
  }
  show($('#pagination'),current>0 || data.items.length>0);
}
function toggleCompare(variant,checked) {
  if(checked)state.selected.set(variant.variantId,variant);else state.selected.delete(variant.variantId);
  $('#compareCount').textContent=state.selected.size;$('#compareButton').disabled=state.selected.size<2;
  document.querySelectorAll(`[data-compare-id="${variant.variantId}"]`).forEach(n=>n.checked=checked);
}
function productCard(initial,group) {
  let selected=initial;
  const media=el('div',{class:'product-media'},group?photo(group.matchedImageUrl,initial.product.name):placeholder(initial.product.category));
  const title=el('h3',{class:'product-title'},initial.product.name),sku=el('p',{class:'sku mb-2'}),price=el('div',{class:'d-flex flex-wrap align-items-baseline gap-1'}),chips=el('div',{class:'spec-chips'});
  const available=el('div',{class:'availability small text-secondary'},group?'Tồn: xem chi tiết theo SKU':'Đang đọc tồn…');
  const checkbox=el('input',{type:'checkbox',class:'form-check-input me-2',checked:state.selected.has(initial.variantId),'data-compare-id':initial.variantId,onchange:e=>toggleCompare(selected,e.target.checked)});
  const add=button('Thêm vào giỏ',()=>addToCart(selected.variantId), 'btn btn-dark add-cart');
  const body=el('div',{class:'product-body'},el('div',{class:'product-brand'},initial.product.brand || initial.product.category),title,sku);
  if(group) {
    const select=el('select',{class:'form-select form-select-sm mb-2','aria-label':`Chọn SKU ${initial.product.name}`,onchange:e=>{selected=group.variants.find(v=>v.variantId===Number(e.target.value));paint();}});
    group.variants.forEach(v=>select.append(el('option',{value:v.variantId},`${v.sku} · ${v.name}`)));body.append(select);
  }
  body.append(chips,price,available,el('div',{class:'card-actions'},button('Xem chi tiết',()=>openDetail(selected.product.productId,selected.variantId),'btn btn-outline-dark'),add),el('label',{class:'compare-check'},checkbox,'Thêm vào so sánh'));
  if(group){const c=credit(group.imageCredit);if(c)body.append(c);}
  const card=el('article',{class:'product-card','data-variant-id':initial.variantId},media,body);
  function paint() {
    sku.textContent=selected.sku;price.replaceChildren(el('span',{class:'price'},money(selected.effectivePrice)));
    if(selected.salePrice!=null)price.append(el('span',{class:'old-price ms-2'},money(selected.price)));
    chips.replaceChildren(...highlights(selected).map(s=>el('span',{class:'spec-chip'},`${specLabel(s.key)} ${s.value || 'Chưa rõ'} ${specUnit(s.unit)}`)));
    checkbox.checked=state.selected.has(selected.variantId);checkbox.setAttribute('data-compare-id',selected.variantId);card?.setAttribute('data-variant-id',selected.variantId);
  }
  paint();return card;
}
function hydrateCard(card,variant,detail) {
  if(!detail.variants.some(v=>v.variantId===variant.variantId)) {
    card.querySelector('.availability').textContent='SKU không còn khả dụng';card.querySelector('.add-cart').disabled=true;return;
  }
  const stock=detail.availability.find(v=>v.variantId===variant.variantId);
  card.querySelector('.availability').textContent=stock?stock.sellableQuantity>0?`Còn ${stock.sellableQuantity} sản phẩm`:'Tạm hết hàng':'Tồn: chưa rõ';
  card.querySelector('.add-cart').disabled=stock?.sellableQuantity===0;
  const image=detail.images.find(v=>v.variantId===variant.variantId);
  if(image) {card.querySelector('.product-media').replaceChildren(photo(image.imageUrl,variant.product.name));const c=credit(image);if(c)card.querySelector('.product-body').append(c);}
}
async function openDetail(productId,variantId) {
  const seq=++detailSequence;modal('#productModal').show();box($('#productModalBody'),'Đang tải chi tiết…','',false,true);
  try {
    const detail=await request(`/api/products/${productId}`);if(seq!==detailSequence)return;
    $('#productModalTitle').textContent=detail.product.name;
    let selected=detail.variants.find(v=>v.variantId===variantId)||detail.variants[0];
    const imageArea=el('div',{}), info=el('div',{}), specs=el('div',{class:'mt-4'}), recommendations=el('section',{class:'mt-4','aria-label':'Phụ kiện tương thích'});
    const select=el('select',{id:'detailVariant',class:'form-select mb-3','aria-label':'Chọn cấu hình SKU',onchange:e=>{selected=detail.variants.find(v=>v.variantId===Number(e.target.value));paint();}});
    detail.variants.forEach(v=>select.append(el('option',{value:v.variantId,selected:v.variantId===selected.variantId},`${v.sku} · ${v.name}`)));
    $('#productModalBody').replaceChildren(el('div',{class:'row g-4'},el('div',{class:'col-md-5'},imageArea),el('div',{class:'col-md-7'},el('p',{class:'eyebrow'},`${detail.product.brand} / ${categoryName(detail.product.category)}`),el('h3',{class:'h4'},detail.product.name),el('p',{class:'text-secondary'},detail.product.description || ''),select,info)),specs,recommendations);
    function paint() {
      const variant=selected, images=detail.images.filter(i=>i.variantId===variant.variantId), stock=detail.availability.find(v=>v.variantId===variant.variantId);
      imageArea.replaceChildren(images.length?photo(images[0].imageUrl,detail.product.name,'detail-photo'):el('div',{class:'detail-placeholder'},placeholder(detail.product.category)));
      if(images.length) {
        const firstCredit=credit(images[0]);if(firstCredit)imageArea.append(firstCredit);
        if(images.length>1)imageArea.append(el('div',{class:'d-flex flex-wrap gap-2 mt-2'},...images.map((i,n)=>button(`Ảnh ${n+1}`,()=>{imageArea.querySelector('img').src=i.imageUrl;const cur=imageArea.querySelector('.credit'),next=credit(i);if(cur&&next)cur.replaceWith(next);else if(cur)cur.remove();else if(next)imageArea.append(next);},'btn btn-sm btn-outline-dark'))));
      }
      const add=button('Thêm vào giỏ',()=>addToCart(variant.variantId),'btn btn-accent');add.disabled=stock?.sellableQuantity===0;
      const c=el('input',{type:'checkbox',class:'form-check-input me-2',checked:state.selected.has(variant.variantId),'data-compare-id':variant.variantId,onchange:e=>toggleCompare(variant,e.target.checked)});
      info.replaceChildren(el('p',{class:'sku'},variant.sku),el('p',{class:'price fs-4'},money(variant.effectivePrice)),el('p',{class:'small'},`Bảo hành ${variant.warrantyMonths} tháng · ${stock?stock.sellableQuantity>0?`Còn ${stock.sellableQuantity} sản phẩm`:'Tạm hết hàng':'Tồn chưa rõ'}`),el('div',{class:'d-flex gap-3 align-items-center flex-wrap'},add,el('label',{},c,'So sánh SKU')));
      const general=generalInformation(detail.product,variant);
      if(general.length)info.append(el('dl',{class:'product-facts small mt-3'},...general.flatMap(([label,value])=>[el('dt',{},label),el('dd',{},value)])));
      const rows=customerSpecs(variant.specifications).map(s=>{const known=Boolean(s.value?.trim());return el('tr',{},el('th',{scope:'row'},specLabel(s.key)),el('td',{},known?`${s.value} ${specUnit(s.unit)}`:'Chưa rõ'));});
      specs.replaceChildren(el('h4',{class:'h5'},'Thông số kỹ thuật'),el('div',{class:'table-responsive'},el('table',{class:'table spec-table'},el('tbody',{},...rows))));
      if(!rows.length)specs.append(el('p',{class:'text-secondary'},'Chưa có thông số kỹ thuật.'));
      const sources=detail.sources.filter(s=>s.variantId===variant.variantId);
      if(sources.some(s=>s.sourceKey==='TECHAPI_CC_BY_SA_V1'))specs.append(el('p',{class:'credit'},safeLink('https://github.com/GetTechAPI/TechAPI','Data from TechAPI'),' · ',safeLink('https://creativecommons.org/licenses/by-sa/4.0/','CC BY-SA 4.0')));
      loadRecommendations(variant.variantId,state.personalization?.enabled?'personalized':'public',recommendations);
    }
    paint();
    $('#productModalBody').scrollTop=0;$('#productModal').scrollTop=0;
    $('#productModalTitle').setAttribute('tabindex','-1');$('#productModalTitle').focus({preventScroll:true});
  } catch(error) {if(seq===detailSequence)box($('#productModalBody'),'Không đọc được sản phẩm',error.message,true);}
}
async function compare() {
  modal('#compareModal').show();box($('#comparisonContent'),'Đang tải bảng so sánh…','',false,true);
  try {
    const p=new URLSearchParams();state.selected.forEach((_,id)=>p.append('variantId',id));
    const data=await request(`/api/products/compare?${p}`);
    const head=el('tr',{},el('th',{scope:'col'},'Thông số'),...data.variants.map(v=>el('th',{scope:'col'},v.product.name,el('p',{class:'sku mt-2'},v.sku),el('p',{class:'price'},money(v.effectivePrice)),button('Bỏ so sánh',()=>{toggleCompare(v,false);if(state.selected.size>=2)compare();else modal('#compareModal').hide();},'btn btn-sm btn-outline-dark'))));
    const rows=data.specificationRows.map(row=>el('tr',{},el('th',{scope:'row'},`${specLabel(row.key)}${row.unit?` (${specUnit(row.unit)})`:''}`),...row.values.map(value=>el('td',{},value.known?value.value:'Chưa rõ'))));
    $('#comparisonContent').replaceChildren(el('div',{class:'table-responsive'},el('table',{class:'table spec-table compare-table'},el('thead',{},head),el('tbody',{},...rows))));
  } catch(error) {box($('#comparisonContent'),'Không thể so sánh',error.message,true);}
}
async function loadRecommendations(variantId,context,target,locked=false) {
  const token=Symbol();target._request=token;const epoch=identity();
  show(target);
  box(target,'Đang tìm phụ kiện tương thích…','',false,true);
  try {
    if(context==='personalized') {
      try {await request('/api/personalization/views',{method:'POST',body:{variantId,eventKey:crypto.randomUUID()},protectedRoute:true});} catch(error) { /* Optional interaction must not hide eligible accessories. */ }
      if(identity()!==epoch)return;
    }
    const data=await request(`/api/products/variants/${variantId}/recommendations?context=${context}&limit=6`,{protectedRoute:context!=='public'});
    if(target._request!==token || identity()!==epoch)return;
    if(context!=='cart' && !data.items.length) {target.replaceChildren();show(target,false);return;}
    target.replaceChildren(el('h4',{class:'h5'},data.personalized?'Phụ kiện tương thích · Dành cho bạn':'Phụ kiện tương thích'));
    if(data.personalizationSource==='DEMO_SYNTHETIC')target.append(el('p',{class:'small text-secondary'},'Dữ liệu mô phỏng DEMO'));
    if(!data.items.length)target.append(el('p',{class:'text-secondary'},'Chưa có phụ kiện đủ điều kiện cho cấu hình này.'));
    const row=el('div',{class:'row g-3'});
    for(const item of data.items) {
      const add=button('Thêm phụ kiện',async()=>{add.disabled=true;try {await addToCart(item.variantId);}finally {if(add.isConnected)add.disabled=locked;}},'btn btn-outline-dark btn-sm');add.disabled=locked;
      const view=()=>openDetail(item.productId,item.variantId);
      const media=button('',view,'recommendation-media');media.setAttribute('aria-label',`Xem chi tiết ${item.productName}`);
      media.append(item.image?photo(item.image.imageUrl,item.productName,'recommendation-photo'):placeholder('MobileAccessory'));
      const title=button(item.productName,view,'recommendation-title');
      const card=el('article',{class:'recommendation-card h-100','data-recommendation-id':item.variantId},media,
        el('h5',{class:'h6'},title),el('p',{class:'sku'},item.sku),el('div',{class:'price mb-2'},money(item.effectivePrice)),el('p',{},item.reason || 'Phụ kiện tương thích'));
      const attribution=credit(item.image);if(attribution)card.append(attribution);
      card.append(add);row.append(el('div',{class:context==='cart'?'col-md-6':'col-md-4'},card));
    }
    target.append(row);
  } catch(error) {if(target._request===token && identity()===epoch)box(target,'Không tải được gợi ý',error.message,true);}
}

async function addToCart(variantId) {
  if(!ensureAuth())return;return cartOperation(async epoch=>{
  try {const cart=await request('/api/cart/items',{method:'POST',body:{variantId,quantity:1},protectedRoute:true});if(epoch!==identity())return;setCart(cart);notice('Đã thêm vào giỏ hàng.');if(location.hash==='#cart')renderCart();}
  catch(error){if(epoch===identity()){notice(error.message,true);loadCart();}}
  });
}
function setCart(cart) {state.cart=cart;$('#cartCount').textContent=cart.items.reduce((n,i)=>n+i.quantity,0);}
async function loadCart() {
  if(!authenticated()) {state.cart=null;$('#cartContent').replaceChildren(button('Kết nối tài khoản',()=>modal('#authModal').show(),'btn btn-dark'));box($('#cartStatus'),'Giỏ hàng theo tài khoản','Vui lòng kết nối tài khoản để đọc giỏ hàng của bạn.');return;}
  return cartOperation(async epoch=>{box($('#cartStatus'),'Đang tải giỏ…','',false,true);
  try {const cart=await request('/api/cart',{protectedRoute:true});if(epoch!==identity())return;setCart(cart);$('#cartStatus').replaceChildren();renderCart();}
  catch(error){if(epoch===identity()){state.cart=null;$('#cartContent').replaceChildren();box($('#cartStatus'),'Không thể tải giỏ hàng',error.message,true);}}
  });
}
async function updateCart(variantId,quantity) {
  return cartOperation(async epoch=>{
  try {const cart=await request(`/api/cart/items/${variantId}`,{method:quantity==null?'DELETE':'PATCH',body:quantity==null?undefined:{quantity},protectedRoute:true});if(epoch!==identity())return;setCart(cart);renderCart();notice('Đã cập nhật giỏ hàng.');}
  catch(error){if(epoch===identity()){notice(error.message,true);loadCart();}}
  });
}
function renderCart() {
  const cart=state.cart;if(!cart)return;
  const locked=cart.status!=='OPEN';
  const left=el('div',{class:'surface'}), right=el('div',{class:'surface'});
  left.append(el('div',{class:'d-flex align-items-center justify-content-between'},el('h2',{class:'h5 mb-0'},'Sản phẩm đã chọn'),button('Tải lại',loadCart,'btn btn-sm btn-outline-dark')));
  if(locked)left.append(el('div',{class:'alert alert-warning mt-3'},'Giỏ đang khóa để thanh toán. Bạn vẫn có thể xem giỏ và theo dõi đơn; không thể sửa số lượng.'));
  if(!cart.items.length)left.append(el('p',{class:'text-secondary mt-4'},'Giỏ hàng đang trống. Chọn thiết bị và quay lại đây.'));
  for(const item of cart.items) {
    const qty=el('input',{class:'form-control quantity-input',type:'number',min:1,step:1,value:item.quantity,disabled:locked,'aria-label':`Số lượng ${item.sku}`});
    const save=button('Cập nhật',()=>{if(qty.reportValidity())updateCart(item.variantId,Number(qty.value));},'btn btn-sm btn-outline-dark');save.disabled=locked;
    const remove=button('Xóa',()=>updateCart(item.variantId,null),'btn btn-sm btn-outline-danger');remove.disabled=locked;
    left.append(el('article',{class:'cart-line','data-cart-variant':item.variantId},el('div',{class:'line-description flex-grow-1'},el('h3',{class:'h6'},item.productName),el('div',{class:'sku'},`${item.sku} · ${item.variantName}`),el('small',{class:'text-secondary'},`Đơn giá: ${money(item.unitPrice)}`)),qty,save,el('strong',{},money(item.lineSubtotal)),remove));
  }
  right.append(el('h2',{class:'h5'},'Tóm tắt giỏ hàng'),el('div',{class:'d-flex justify-content-between border-bottom py-3'},el('span',{},'Tạm tính'),el('strong',{id:'cartSubtotal',class:'price'},money(cart.subtotal))),el('p',{class:'muted-note mt-3'},'Tổng thanh toán và thuế được hiển thị trong đơn hàng.'));
  const saved=state.pending;
  if(saved) {
    right.append(el('div',{class:'alert alert-info small'},'Có yêu cầu checkout đã lưu trong phiên. Gửi lại dùng cùng khóa và cùng thông tin ban đầu.'),button('Gửi lại yêu cầu đã lưu',submitSavedCheckout,'btn btn-dark w-100 mb-2'));
    if(saved.orderId)right.append(button('Xem đơn đang theo dõi',()=>goOrder(saved.orderId),'btn btn-outline-dark w-100 mb-2'));
    if(!locked)right.append(button('Bắt đầu yêu cầu mới',()=>{state.pending=null;savePending();renderCart();},'btn btn-link w-100'));
  }
  if(!locked && cart.items.length && !saved) {
    if(configuration().deploymentMode==='main' && !configuration().paymentConfigured)right.append(el('p',{class:'alert alert-warning'},'Thanh toán trực tuyến hiện chưa khả dụng. Vui lòng quay lại sau.'));
    else right.append(checkoutForm());
  }
  if(locked && !saved)right.append(el('p',{class:'muted-note'},'Đơn đang được backend đối soát. Nếu đã có ID đơn, bạn có thể tra cứu.'),el('a',{class:'btn btn-outline-dark w-100',href:'#order'},'Tra cứu đơn hàng'));
  const recs=el('section',{class:'mt-4','aria-label':'Phụ kiện trong ngữ cảnh giỏ hàng'});
  if(cart.items.length) {
    const selector=el('select',{class:'form-select mb-3',id:'cartPrimary','aria-label':'Sản phẩm chính để gợi ý',onchange:e=>loadRecommendations(Number(e.target.value),'cart',recs,locked)});
    cart.items.forEach(i=>selector.append(el('option',{value:i.variantId},`${i.productName} · ${i.sku}`)));left.append(el('label',{for:'cartPrimary',class:'form-label mt-4'},'Gợi ý phụ kiện cho'),selector,recs);
    loadRecommendations(cart.items[0].variantId,'cart',recs,locked);
  }
  $('#cartContent').replaceChildren(el('div',{class:'row g-4 mt-1'},el('div',{class:'col-lg-8'},left),el('div',{class:'col-lg-4'},right)));
}
function checkoutForm() {
  const form=el('form',{id:'checkoutForm',class:'mt-4',onsubmit:async e=>{e.preventDefault();const epoch=identity();await cartQueue;if(epoch!==identity() || !form.reportValidity())return;const f=new FormData(form),field=n=>f.get(n)?.trim() || null;
    const payload={recipientName:{displayName:field('displayName')},shippingContact:{phoneNumber:field('phoneNumber'),addressLine:field('addressLine'),ward:field('ward'),district:field('district'),provinceOrCity:field('provinceOrCity'),postalCode:field('postalCode'),countryCode:field('countryCode'),deliveryInstructions:field('deliveryInstructions')},paymentMethod:field('paymentMethod'),expectedTotal:state.cart.subtotal};
    state.pending={scope:state.scope,key:crypto.randomUUID(),payload,orderId:null};savePending();await submitSavedCheckout();}});
  form.append(el('h3',{class:'h6'},'Thông tin nhận hàng'));
  const fields=[['displayName','Tên người nhận',true,255,'name'],['phoneNumber','Số điện thoại',true,32,'tel'],['addressLine','Số nhà, tên đường',true,255,'street-address'],['ward','Phường / xã',false,255,'address-level3'],['district','Quận / huyện',false,255,'address-level2'],['provinceOrCity','Tỉnh / thành phố',false,255,'address-level1'],['postalCode','Mã bưu chính',false,32,'postal-code'],['countryCode','Mã quốc gia (2 ký tự)',true,2,'country'],['deliveryInstructions','Ghi chú giao hàng',false,500,'off']];
  for(const [name,label,required,max,auto] of fields)form.append(el('label',{for:name,class:'form-label small mt-2'},`${label}${required?' *':''}`),el('input',{id:name,name,class:'form-control',required,maxlength:max,autocomplete:auto,type:name==='phoneNumber'?'tel':'text',pattern:name==='countryCode'?'[A-Za-z]{2}':required?'.*[^\\s\\u0085\\u001c-\\u001f].*':null}));
  form.append(el('label',{for:'paymentMethod',class:'form-label small mt-3'},'Phương thức thanh toán *'),el('select',{id:'paymentMethod',name:'paymentMethod',class:'form-select',required:true},...Object.entries(paymentLabels).filter(([value])=>configuration().deploymentMode!=='main' || configuration().paymentMethods.includes(value)).map(([value,label])=>el('option',{value},label))),el('button',{class:'btn btn-accent w-100',type:'submit'},'Đặt hàng và thanh toán'));
  return form;
}
function savePending() {
  try {if(state.pending)sessionStorage.setItem(pendingStorage,JSON.stringify(state.pending));else sessionStorage.removeItem(pendingStorage);}
  catch {notice('Trình duyệt không lưu được phiên checkout. Giữ tab này để retry cùng yêu cầu.',true);}
}
let checkoutSending=false;
async function submitSavedCheckout() {
  if(checkoutSending || !state.pending || !ensureAuth())return;
  const epoch=identity(), pending=state.pending;if(pending.scope!==state.scope)return;
  checkoutSending=true;box($('#cartStatus'),'Đang gửi yêu cầu checkout…','Giữ nguyên yêu cầu nếu kết nối bị gián đoạn.',false,true);
  document.querySelectorAll('#checkoutForm input,#checkoutForm select,#checkoutForm button').forEach(n=>n.disabled=true);
  try {
    const order=await request('/api/checkout',{method:'POST',protectedRoute:true,headers:{'Idempotency-Key':pending.key},body:pending.payload});
    if(epoch!==identity())return;
    pending.orderId=order.orderId;savePending();state.order=order;$('#cartStatus').replaceChildren();goOrder(order.orderId,order);
  } catch(error) {if(epoch===identity()) {box($('#cartStatus'),'Checkout chưa hoàn tất',error.message,true);renderCart();}}
  finally {checkoutSending=false;}
}
function goOrder(id,order=null) {
  $('#orderId').value=id;state.order=order;state.freshCheckoutOrderId=order?.orderId;
  const hash=`#order/${id}`;if(location.hash===hash)route();else location.hash=hash;
}
async function refreshOrder(id,quiet=false) {
  if(!authenticated()) {box($('#orderStatus'),'Cần kết nối tài khoản','Chỉ chủ sở hữu được xem đơn.');return;}
  const epoch=identity(),sequence=++orderReadSequence;if(!quiet)box($('#orderStatus'),'Đang tải trạng thái đơn…','',false,true);
  try {
    const order=await request(`/api/orders/${id}`,{protectedRoute:true});if(epoch!==identity() || sequence!==orderReadSequence || !location.hash.startsWith('#order'))return;
    state.order=order;$('#orderStatus').replaceChildren();renderOrder(order);scheduleOrder(order);
  } catch(error) {if(epoch===identity() && sequence===orderReadSequence){
    box($('#orderStatus'),'Không thể cập nhật đơn',error.message,true);if(!quiet || [401,403,404].includes(error.status))$('#orderContent').replaceChildren();clearTimeout(orderTimer);
    if(quiet && ![400,401,403,404].includes(error.status) && !document.hidden && location.hash.startsWith('#order'))orderTimer=setTimeout(()=>refreshOrder(id,true),10000);
  }}
}
function scheduleOrder(order) {clearTimeout(orderTimer);if(['PENDING','PENDING_PAYMENT','PENDING_REVIEW'].includes(order.status) && !document.hidden)orderTimer=setTimeout(()=>refreshOrder(order.orderId,true),5000);}
function renderOrder(order) {
  const pending=['PENDING','PENDING_PAYMENT','PENDING_REVIEW'].includes(order.status), failed=order.status==='CANCELLED';
  const status=el('div',{class:`order-banner ${pending?'pending':failed?'failed':''}`},el('p',{class:'eyebrow mb-1'},order.orderNumber),el('h2',{id:'orderState',class:'h4'},orderLabels[order.status] || order.status),el('p',{class:'mb-0 small'},pending?'Đơn hàng đang chờ xác nhận thanh toán. Trạng thái sẽ tự cập nhật.':failed?'Đơn đã bị hủy. Hãy kiểm tra giỏ và tồn trước khi tạo yêu cầu mới.':'Đơn hàng đã được xác nhận.'));
  const items=el('div',{class:'surface'},el('h3',{class:'h5'},'Sản phẩm trong đơn'));
  order.items.forEach(i=>items.append(el('div',{class:'cart-line'},el('div',{class:'flex-grow-1'},el('strong',{},i.variantName),el('div',{class:'sku'},i.sku)),el('span',{},`× ${i.quantity}`),el('strong',{},money(i.lineTotal)))));
  items.append(el('div',{class:'d-flex justify-content-between pt-3'},el('span',{},'Thuế'),el('span',{},money(order.taxAmount))),el('div',{class:'d-flex justify-content-between pt-2'},el('strong',{},'Tổng đơn'),el('strong',{class:'price'},money(order.totalAmount))));
  const contact=order.shippingContact,info=el('div',{class:'surface'},el('h3',{class:'h5'},'Giao hàng & thanh toán'),el('p',{},contact.recipientName.displayName),el('p',{class:'small'},contact.phoneNumber),el('p',{class:'small'},[contact.addressLine,contact.ward,contact.district,contact.provinceOrCity,contact.countryCode].filter(Boolean).join(', ')),el('hr'),el('p',{},paymentLabels[order.paymentMethod] || order.paymentMethod),el('p',{class:'small'},`Thanh toán: ${order.payment?.status || 'Chưa rõ'}`),el('p',{class:'small'},`ID đơn: ${order.orderId}`));
  if(order.nextAction && pending)info.append(el('h4',{class:'h6'},'Thông tin thanh toán'),el('p',{class:'small text-break',id:'nextAction'},order.nextAction));
  if(!order.nextAction && pending)info.append(el('p',{class:'muted-note',id:'continuationStatus'},'Phản hồi hiện tại chưa có hướng dẫn tiếp theo từ provider hoặc hướng dẫn đã hết hiệu lực. Hệ thống đang đối soát thanh toán.'));
  $('#orderContent').replaceChildren(status,el('div',{class:'order-grid'},items,info),el('div',{class:'d-flex gap-2 mt-3 flex-wrap'},button('Cập nhật trạng thái',()=>refreshOrder(order.orderId),'btn btn-dark'),el('a',{href:'#cart',class:'btn btn-outline-dark'},'Về giỏ hàng')));
  // Confirmation/decline can change the cart in another request or the SD09 job.
  // Read its current contents through the identity-scoped queue; never infer a zero count from an old order.
  if(!pending && authenticated())loadCart();
}

function cancelVoice() {voiceSequence++;voiceAbort?.abort();clearTimeout(recordTimer);if(recorder?.state==='recording')recorder.stop();stream?.getTracks().forEach(t=>t.stop());stream=null;show($('#stopAudio'),false);$('#recordAudio').disabled=false;}
async function transcribe(file) {
  const seq=++voiceSequence;voiceAbort?.abort();voiceAbort=new AbortController();show($('#transcriptForm'),false);
  if(file.size===0 || file.size>10*1024*1024) {box($('#voiceStatus'),'Audio không hợp lệ','Chọn tệp có dữ liệu và không quá 10 MiB.',true);return;}
  box($('#voiceStatus'),'Đang nhận dạng…','Bạn có thể quay về nhập văn bản bất cứ lúc nào.',false,true);
  const data=new FormData();data.append('audio',file,file.name || 'recording.webm');
  try {
    const result=await request('/api/products/search/voice/transcriptions',{method:'POST',body:data,signal:voiceAbort.signal});if(seq!==voiceSequence)return;
    $('#transcript').value=result.transcription.transcript;$('#transcript').maxLength=result.maxQueryChars || 255;
    box($('#voiceStatus'),'Đã nhận dạng','Kiểm tra và xác nhận văn bản bên dưới.');show($('#transcriptForm'));$('#transcript').focus();
  } catch(error) {if(seq===voiceSequence)box($('#voiceStatus'),'Không thể nhận dạng',error.message,true);}
}
async function recordAudio() {
  cancelVoice();show($('#transcriptForm'),false);
  if(!navigator.mediaDevices?.getUserMedia || !window.MediaRecorder) {box($('#voiceStatus'),'Không hỗ trợ ghi âm','Dùng HTTPS/localhost và trình duyệt hỗ trợ microphone, hoặc tải audio / nhập văn bản.',true);return;}
  const mime=['audio/webm;codecs=opus','audio/ogg;codecs=opus','audio/webm','audio/ogg'].find(v=>MediaRecorder.isTypeSupported(v));
  if(!mime) {box($('#voiceStatus'),'Không có định dạng ghi âm phù hợp','Hãy tải WAV/MP3 hoặc nhập văn bản.',true);return;}
  const seq=voiceSequence;
  try {
    const active=await navigator.mediaDevices.getUserMedia({audio:true});
    if(seq!==voiceSequence || state.mode!=='voice'){active.getTracks().forEach(t=>t.stop());return;}
    stream=active;const chunks=[];recorder=new MediaRecorder(stream,{mimeType:mime});
    recorder.ondataavailable=e=>{if(e.data.size)chunks.push(e.data);};
    recorder.onstop=()=>{clearTimeout(recordTimer);active.getTracks().forEach(t=>t.stop());show($('#stopAudio'),false);$('#recordAudio').disabled=false;if(seq===voiceSequence)transcribe(new File(chunks,`recording.${mime.includes('ogg')?'ogg':'webm'}`,{type:mime}));};
    recorder.onerror=()=>{cancelVoice();box($('#voiceStatus'),'Ghi âm bị gián đoạn','Thử tải audio hoặc nhập văn bản.',true);};
    recorder.start();$('#recordAudio').disabled=true;show($('#stopAudio'));box($('#voiceStatus'),'Đang ghi âm…','Nhấn dừng để nhận dạng. Tự dừng sau 28 giây.');recordTimer=setTimeout(()=>{if(recorder.state==='recording')recorder.stop();},28000);
  } catch(error) {box($('#voiceStatus'),'Không truy cập được microphone',error.name==='NotAllowedError'?'Quyền microphone bị từ chối. Bạn có thể tải audio hoặc tiếp tục nhập văn bản.':'Microphone không sẵn sàng. Hãy tải audio hoặc nhập văn bản.',true);}
}
async function chooseImage(file) {
  if(!file)return;state.image=null;$('#searchImage').disabled=true;$('#imageStatus').replaceChildren();
  if(state.preview)URL.revokeObjectURL(state.preview);show($('#imagePreview'),false);
  if(file.size===0 || file.size>8*1024*1024) {box($('#imageStatus'),'Ảnh không hợp lệ','Chọn ảnh không rỗng, tối đa 8 MiB.',true);return;}
  try {
    const bytes=new Uint8Array(await file.slice(0,8).arrayBuffer());const png=bytes[0]===137&&bytes[1]===80&&bytes[2]===78&&bytes[3]===71, jpg=bytes[0]===255&&bytes[1]===216&&bytes[2]===255;
    if(!png&&!jpg)throw new Error('Chỉ nhận PNG/JPEG thực, không nhận SVG/GIF/WebP.');
    const image=await createImageBitmap(file);const pixels=image.width*image.height;image.close();if(pixels>20000000)throw new Error('Ảnh vượt 20 triệu điểm ảnh.');
    state.image=file;state.preview=URL.createObjectURL(file);$('#imagePreview').src=state.preview;show($('#imagePreview'));$('#searchImage').disabled=false;
  } catch(error) {box($('#imageStatus'),'Không đọc được ảnh',error.message || 'Ảnh bị hỏng.',true);}
}
async function applyIdentity(value) {
  if(!crypto.subtle || !crypto.randomUUID){box($('#authStatus'),'Cần HTTPS hoặc localhost','Trình duyệt cần Web Crypto để bảo vệ phạm vi phiên và tạo khóa checkout.',true);return;}
  connect(value);state.personalization=null;show($('#personalizationSettings'),false);state.authEpoch++;state.cart=null;state.order=null;state.pending=null;clearTimeout(orderTimer);$('#cartCount').textContent='0';$('#cartContent').replaceChildren();$('#orderContent').replaceChildren();$('#authButton').classList.remove('auth-active');$('#authButton').textContent='Tài khoản';
  const epoch=identity();
  try {
    if(['main','demo'].includes(configuration().deploymentMode) && configuration().authenticationMode==='jwt') {
      const account=await request('/api/account/bootstrap',{method:'POST',protectedRoute:true});if(epoch!==identity())return;
      setSubjectScope(`${account.issuer}:${account.customerId}:${account.subject}`);
    }
    const scope=await identityScope();if(epoch!==identity())return;state.scope=scope;
    try {const saved=JSON.parse(sessionStorage.getItem(pendingStorage));if(saved?.scope===state.scope)state.pending=saved;else sessionStorage.removeItem(pendingStorage);} catch {sessionStorage.removeItem(pendingStorage);}
    const cart=await request('/api/cart',{protectedRoute:true});if(epoch!==identity())return;setCart(cart);$('#authButton').classList.add('auth-active');$('#authButton').textContent='Đã kết nối';box($('#authStatus'),'Đã kết nối','Bạn có thể tiếp tục mua sắm và theo dõi đơn hàng.');closeAuthDialog();$('#credential').value='';
    if(new URLSearchParams(location.search).has('paymentReturn') && state.pending?.orderId)history.replaceState(null,'',`/#order/${state.pending.orderId}`);
    await loadPersonalization(epoch);
    route();
  }
  catch(error){if(epoch===identity()){disconnect();state.scope=null;state.pending=null;box($('#authStatus'),'Không thể kết nối',error.message,true);}}
}
async function loadPersonalization(epoch=identity()) {
  try {
    const prefs=await request('/api/personalization/preferences',{protectedRoute:true});if(epoch!==identity())return;
    state.personalization=prefs;$('#personalizationEnabled').checked=prefs.enabled;
    $('#personalizationStatus').textContent=prefs.demoSynthetic?'Tài khoản minh họa dùng dữ liệu mô phỏng DEMO.':'';
    show($('#personalizationSettings'),prefs.available);
  } catch(error) {if(epoch===identity())state.personalization=null;}
}
$('#personalizationEnabled').addEventListener('change',async e=>{
  const epoch=identity(),input=e.target;input.disabled=true;
  try {
    const prefs=await request('/api/personalization/preferences',{method:'PUT',body:{enabled:input.checked},protectedRoute:true});
    if(epoch!==identity())return;state.personalization=prefs;input.checked=prefs.enabled;
    $('#personalizationStatus').textContent=prefs.enabled?'Đã bật gợi ý dành cho bạn.':'Đã tắt và xóa lịch sử tương tác dùng cho gợi ý.';
    closeDialog('#productModal');if(location.hash==='#cart')loadCart();
  } catch(error) {if(epoch===identity()){input.checked=Boolean(state.personalization?.enabled);$('#personalizationStatus').textContent=error.message;}}
  finally {input.disabled=false;}
});
function signOut() {
  disconnect();state.personalization=null;show($('#personalizationSettings'),false);state.authEpoch++;clearTimeout(orderTimer);state.cart=null;state.order=null;state.pending=null;state.scope=null;sessionStorage.removeItem(pendingStorage);$('#credential').value='';$('#cartCount').textContent='0';$('#cartContent').replaceChildren();$('#orderContent').replaceChildren();$('#authButton').classList.remove('auth-active');$('#authButton').textContent='Tài khoản';box($('#authStatus'),'Đã ngắt kết nối','Thông tin xác thực và phiên checkout đã được xóa khỏi tab.');route();
  if(sso?.authenticated)sso.logout({redirectUri:location.origin+'/'}).catch(()=>notice('Không thể kết thúc phiên đăng nhập tại nhà cung cấp.',true));
}
function route() {
  clearTimeout(orderTimer);orderReadSequence++;const hash=location.hash.slice(1), view=hash.startsWith('order')?'order':hash==='cart'?'cart':'catalog';
  for(const value of ['catalog','cart','order'])show($(`#${value}View`),view===value);
  if(view==='cart')loadCart();
  if(view==='order') {
    const id=hash.split('/')[1] || state.pending?.orderId;$('#orderContent').replaceChildren();
    if(id && /^\d+$/.test(String(id))) {
      $('#orderId').value=id;if(state.order?.orderId===Number(id))renderOrder(state.order);
      if(state.order?.orderId===Number(id) && state.freshCheckoutOrderId===Number(id)){state.freshCheckoutOrderId=null;scheduleOrder(state.order);}else refreshOrder(id);
    } else box($('#orderStatus'),'Tra cứu đơn của bạn','Nhập ID đơn hàng; backend kiểm tra quyền sở hữu.');
  }
}

$('#searchForm').addEventListener('submit',e=>{e.preventDefault();state.retrieval='text';search(true);});
$('#query').addEventListener('input',syncClearSearch);
$('#clearSearch').addEventListener('click',()=>{$('#query').value='';syncClearSearch();state.retrieval='text';$('#query').focus();search(true);});
$('#filterForm').addEventListener('submit',e=>{e.preventDefault();search(true);});
$('#sort').addEventListener('change',()=>search(true));
$('#clearFilters').addEventListener('click',()=>{$('#filterForm').reset();search(true);});
$('#previousPage').addEventListener('click',()=>{if(state.page>0)goToPage(state.page-1);});
$('#nextPage').addEventListener('click',()=>goToPage(state.page+1));
for(const mode of ['text','voice','image'])$(`#${mode}Mode`).addEventListener('click',()=>{setMode(mode);if(mode==='text')search(true);});
document.querySelectorAll('.back-text').forEach(n=>n.addEventListener('click',()=>{setMode('text');search(true);}));
$('#compareButton').addEventListener('click',compare);
$('#recordAudio').addEventListener('click',recordAudio);$('#stopAudio').addEventListener('click',()=>{if(recorder?.state==='recording')recorder.stop();});
$('#audioFile').addEventListener('change',e=>{cancelVoice();if(e.target.files[0])transcribe(e.target.files[0]);e.target.value='';});
$('#transcriptForm').addEventListener('submit',e=>{e.preventDefault();const text=$('#transcript').value.trim();if(!text){$('#transcript').setCustomValidity('Nhập văn bản không rỗng.');$('#transcript').reportValidity();return;}$('#query').value=text;syncClearSearch();state.retrieval='text';search(true);notice('Đã tìm theo bản chép lời bạn xác nhận.');});
$('#transcript').addEventListener('input',e=>e.target.setCustomValidity(''));
$('#imageFile').addEventListener('change',e=>{chooseImage(e.target.files[0]);e.target.value='';});
$('#imageDrop').addEventListener('dragover',e=>{e.preventDefault();$('#imageDrop').classList.add('dragging');});
$('#imageDrop').addEventListener('dragleave',()=>$('#imageDrop').classList.remove('dragging'));
$('#imageDrop').addEventListener('drop',e=>{e.preventDefault();$('#imageDrop').classList.remove('dragging');chooseImage(e.dataTransfer.files[0]);});
$('#searchImage').addEventListener('click',()=>{state.retrieval='image';search(true);});
$('#orderLookup').addEventListener('submit',e=>{e.preventDefault();if($('#orderLookup').reportValidity())goOrder($('#orderId').value);});
$('#authForm').addEventListener('submit',e=>{e.preventDefault();if($('#credential').value.trim())applyIdentity($('#credential').value);});
$('#signOut').addEventListener('click',signOut);$('#dismissNotification').addEventListener('click',()=>show($('#notification'),false));
$('#oidcLogin').addEventListener('click',()=>sso?.login({redirectUri:location.origin+'/'}));
$('#oidcLogout').addEventListener('click',signOut);
$('#productModal').addEventListener('hidden.bs.modal',()=>{detailSequence++;});
window.addEventListener('hashchange',route);
document.addEventListener('visibilitychange',()=>{if(document.hidden){clearTimeout(orderTimer);cancelVoice();}else if(location.hash.startsWith('#order') && state.order)refreshOrder(state.order.orderId,true);});
window.addEventListener('pagehide',()=>{cancelVoice();if(state.preview)URL.revokeObjectURL(state.preview);});
async function start() {
  try {
    const config=await loadConfiguration();
    show($('#environment'),false);
    if(config.deploymentMode==='main') {
      const readiness=await request('/api/storefront/readiness');
      const labels={APPROVED_CATALOG_EMPTY:'chưa có catalog được duyệt bán',PAYMENT_NOT_CONFIGURED:'chưa cấu hình thanh toán',EMAIL_NOT_CONFIGURED:'chưa cấu hình email xác nhận'};
      if(readiness.status!=='READY') {$('#environment').textContent='Cần cấu hình: '+readiness.missing.map(key=>labels[key]||key).join(' · ');show($('#environment'));}
    }
    $('#authDescription').textContent=config.authenticationMode==='test'?'Chế độ test: nhập auth subject của tài khoản ACTIVE có sẵn trong database test. Đây không phải đăng nhập production.':config.authenticationMode==='jwt'?'Backend xác thực JWT qua identity provider đã cấu hình. Dán access token được cấp cho tài khoản của bạn; trang này không cấp token.':'Chưa cấu hình identity provider. Danh mục công khai hoạt động; giỏ và checkout cần cấu hình xác thực phía backend.';
    $('#credentialLabel').textContent=config.testMode?'Auth subject (chỉ test)':'Access token';show($('#authForm'),['test','jwt'].includes(config.authenticationMode));
    if(config.authenticationMode==='jwt' && config.oidcUrl && config.oidcRealm && config.oidcClientId) {
      show($('#authForm'),false);show($('#oidcActions'));$('#authDescription').textContent='Đăng nhập hoặc đăng ký tài khoản tại cổng xác thực TechZone. Mật khẩu do cổng xác thực xử lý.';
      const {default:Keycloak}=await import('./vendor/keycloak/keycloak.js');
      sso=new Keycloak({url:config.oidcUrl,realm:config.oidcRealm,clientId:config.oidcClientId});
      const loggedIn=await sso.init({onLoad:'check-sso',pkceMethod:'S256',checkLoginIframe:false,responseMode:'query'});
      $('#oidcLogin').disabled=false;
      if(loggedIn) {
        setTokenRefresher(async()=>{await sso.updateToken(30);return sso.token;});
        await applyIdentity(sso.token);
      }
    }
  } catch(error) {box($('#authStatus'),'Không đọc được cấu hình xác thực',error.message,true);show($('#authForm'),false);}
  restoreStateFromUrl();
  await search(false);route();
}
start();
