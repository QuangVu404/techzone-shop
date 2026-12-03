export class ApiError extends Error {
  constructor(status, body) {
    const hints = {400:'Dữ liệu chưa hợp lệ. Kiểm tra các trường nhập.',401:'Vui lòng kết nối lại tài khoản.',403:'Tài khoản không có quyền thực hiện thao tác này.',404:'Không tìm thấy dữ liệu hoặc dữ liệu không còn được phép truy cập.',409:'Dữ liệu đã thay đổi, hết tồn hoặc giỏ đang bị khóa. Hãy tải lại dữ liệu.',413:'Tệp vượt giới hạn dung lượng hoặc thời lượng.',415:'Định dạng tệp không được hỗ trợ.',422:'Tệp rỗng, hỏng hoặc không có nội dung sử dụng được.',503:'Dịch vụ tạm không khả dụng. Bạn có thể thử lại hoặc tiếp tục tìm bằng văn bản.'};
    const mediaHints={NO_SPEECH:'Không phát hiện lời nói sử dụng được. Thử ghi lại hoặc nhập văn bản.',EMPTY_AUDIO:'Audio rỗng. Hãy chọn tệp khác.',AUDIO_TOO_LONG:'Audio dài quá giới hạn 30 giây.',ASR_UNAVAILABLE:'Nhận dạng giọng nói tạm không khả dụng. Bạn có thể tiếp tục nhập văn bản.',IMAGE_SEARCH_UNAVAILABLE:'Tìm kiếm ảnh tạm không khả dụng. Bạn có thể tiếp tục nhập văn bản.'};
    super(`${mediaHints[body?.code] || hints[status] || 'Không thể hoàn thành yêu cầu.'}${body?.detail ? ` ${body.detail}` : body?.message ? ` ${body.message}` : ''}`);
    this.status=status; this.code=body?.code;
  }
}
let config = {authenticationMode:'deny',testMode:false}, credential='',subjectScope='',tokenRefresher=null;
let identityVersion=0;
export const identity = () => identityVersion;
export const authenticated = () => Boolean(credential);
export const configuration = () => config;
export function connect(value) { credential=value.trim();subjectScope='';identityVersion++; }
export function disconnect() { credential='';subjectScope='';tokenRefresher=null;identityVersion++; }
export function setSubjectScope(value) {subjectScope=value;}
export function setTokenRefresher(value) {tokenRefresher=value;}
export async function identityScope() {
  const bytes=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(`${config.authenticationMode}:${subjectScope || credential}`));
  return Array.from(new Uint8Array(bytes),b=>b.toString(16).padStart(2,'0')).join('');
}
export async function request(path, {method='GET',body,headers={},protectedRoute=false,timeout=60000,signal}={}) {
  if(protectedRoute && !credential) throw new ApiError(401);
  if(protectedRoute && tokenRefresher) {
    const epoch=identityVersion;
    try {const fresh=await tokenRefresher();if(epoch!==identityVersion || !fresh)throw new Error();credential=fresh;} catch {throw new ApiError(401);}
  }
  const h=new Headers(headers);
  if(protectedRoute && credential) {
    if(config.authenticationMode==='test' && config.testMode===true && config.testSubjectHeader) h.set(config.testSubjectHeader,credential);
    else if(config.authenticationMode==='jwt') h.set('Authorization',`Bearer ${credential}`);
    else throw new ApiError(401);
  }
  if(body && !(body instanceof FormData)) {h.set('Content-Type','application/json');body=JSON.stringify(body);}
  const controller=new AbortController(), timer=setTimeout(()=>controller.abort(),timeout);
  const abort=()=>controller.abort();signal?.addEventListener('abort',abort,{once:true});
  try {
    const response=await fetch(path,{method,headers:h,body,signal:controller.signal,credentials:'omit',cache:'no-store',redirect:'error'});
    const text=await response.text();let result;
    try {result=text?JSON.parse(text):null;} catch {throw new Error('Phản hồi máy chủ không hợp lệ.');}
    if(!response.ok)throw new ApiError(response.status,result);
    return result;
  } catch(error) {
    if(error instanceof ApiError)throw error;
    if(signal?.aborted)throw error;
    throw new Error('Mất kết nối hoặc yêu cầu quá thời gian. Hãy thử lại. Với checkout, dùng lại yêu cầu đang lưu.');
  } finally {clearTimeout(timer);signal?.removeEventListener('abort',abort);}
}
export async function loadConfiguration() {config=await request('/api/storefront/config');return config;}
