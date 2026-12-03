// Presentation labels only. Values and verification always come from the catalog API.
const labels={DISPLAY_PANEL_DESCRIPTION:'Đặc tính tấm nền',HDR_STANDARD:'Chuẩn HDR',WEIGHT_MIN:'Khối lượng từ',WEIGHT_RANGE:'Khối lượng tùy cấu hình (g)',WEIGHT_NOTE:'Điều kiện cân nặng',RESPONSE_TIME_NOTE:'Điều kiện đo phản hồi',SUPPORTED_SCREEN_SIZE:'Cỡ màn hình hỗ trợ',SUPPORTED_ASPECT_RATIO:'Tỷ lệ màn hình hỗ trợ',CPU_ARCHITECTURE:'Kiến trúc bộ xử lý',SPEAKERS:'Loa tích hợp',VESA_MOUNT:'Ngàm VESA',AUDIO_JACK:'Cổng âm thanh',RAM:'RAM',STORAGE:'Dung lượng lưu trữ',CPU:'Bộ xử lý',GPU:'Đồ họa',GPU_TYPE:'Loại đồ họa',SOC:'Chipset',OS:'Hệ điều hành',OS_VERSION:'Phiên bản hệ điều hành',DISPLAY_SIZE:'Kích thước màn hình',DISPLAY_RESOLUTION:'Độ phân giải',DISPLAY_TYPE:'Công nghệ màn hình',DISPLAY_PPI:'Mật độ điểm ảnh',PANEL_TYPE:'Tấm nền',REFRESH_RATE:'Tần số quét',RESPONSE_TIME:'Thời gian phản hồi',ASPECT_RATIO:'Tỷ lệ khung hình',HDR:'HDR',CURVATURE:'Độ cong',ADAPTIVE_SYNC:'Đồng bộ hình ảnh',BATTERY:'Dung lượng pin',WEIGHT:'Khối lượng',PORTS:'Cổng kết nối',CONNECTOR:'Chuẩn kết nối',USB:'USB',WIFI:'Wi-Fi',BLUETOOTH:'Bluetooth',CELLULAR:'Mạng di động',SIM:'SIM',NFC:'NFC',GPS:'Định vị',CAMERA_REAR:'Camera sau',CAMERA_FRONT:'Camera trước',CHARGING_WIRED:'Sạc có dây',CHARGING_WIRELESS:'Sạc không dây',HEIGHT:'Chiều cao',WIDTH:'Chiều rộng',THICKNESS:'Độ dày',IP_RATING:'Kháng bụi/nước',MODEL_NUMBER:'Mã model',CODENAME:'Tên mã',REGION:'Thị trường',NETWORK_TECHNOLOGY:'Công nghệ mạng',MATERIAL:'Chất liệu',MATERIALS:'Chất liệu',COLOR:'Màu sắc'};
const metadata=new Set(['MODEL','DATA_LICENSE','UPSTREAM_REFERENCE','UPSTREAM_REFERENCES','UPSTREAM_VERIFIED','RELEASE_DATE','CONDITION','STORAGE_OPTIONS']);
export const categoryName=value=>({Computer:'Máy tính',Smartphone:'Điện thoại',Peripheral:'Thiết bị ngoại vi',MobileAccessory:'Phụ kiện di động'}[value] || value || 'Thiết bị');
Object.assign(labels,{RAM_TYPE:'Loại RAM',STORAGE_TYPE:'Loại lưu trữ',PORT_LAYOUT:'Bố trí cổng',POWER_DELIVERY:'Công suất cấp nguồn',OUTPUT_CONNECTOR:'Cổng đầu ra',DEVICE_MODEL:'Model thiết bị',SUPPORTED_MODEL:'Model hỗ trợ',DPI:'Độ phân giải cảm biến',BUTTONS:'Số nút',BATTERY_TYPE:'Loại pin',MAX_LOAD:'Tải trọng',SWITCH_TYPE:'Loại switch'});
export const specLabel=key=>labels[key] || key.replaceAll('_',' ');
Object.assign(labels,{USB_DATA_CONNECTOR:'Cổng dữ liệu',CABLE_CONNECTORS:'Hai đầu cáp',DATA_TRANSFER_SUPPORTED:'Truyền dữ liệu',BASIC_OUTPUT_VOLTAGE:'Điện áp sạc cơ bản'});
export const specUnit=unit=>({INCH:'inch',HZ:'Hz',MAH:'mAh',WH:'Wh',KG:'kg',G:'g',MS:'ms',W:'W',V:'V',MM:'mm',PPI:'ppi'}[unit] || unit || '');
export const customerSpecs=specs=>specs.filter(s=>!metadata.has(s.key) && !s.key.startsWith('TECHAPI_') && !s.key.startsWith('SOURCE_'));
export const sourceName=value=>value==='TECHZONE_TGDD_V1'?'Thế Giới Di Động':value==='TECHAPI_CC_BY_SA_V1'?'TechAPI':['TECHZONE_FIXTURE_V1','TECHZONE_CONFIGURATION_V1'].includes(value)?'TechZone':(value || 'Chưa có nguồn').replace(/\s+demo\s+catalogue/gi,'');
export function generalInformation(product,variant) {
  const labels={computerType:'Loại máy',formFactor:'Kiểu dáng',operatingSystemFamily:'Nền tảng',biometricMethods:'Sinh trắc học',ipRating:'Kháng bụi/nước',peripheralType:'Loại thiết bị',connectionTypes:'Kết nối',accessoryType:'Loại phụ kiện',materials:'Chất liệu'};
  const values={Laptop:'Máy tính xách tay',Notebook:'Máy tính xách tay',Clamshell:'Gập vỏ sò',Convertible:'Gập xoay cảm ứng',Slate:'Dạng thanh',Foldable:'Màn hình gập',Dock:'Dock mở rộng',Mouse:'Chuột',Keyboard:'Bàn phím',Monitor:'Màn hình',PowerBank:'Pin sạc dự phòng',Charger:'Củ sạc nhanh',Cable:'Cáp sạc & dữ liệu',PrivacyFilter:'Tấm lọc riêng tư',MonitorArm:'Tay treo màn hình',PhoneCase:'Ốp điện thoại',fingerprint:'Vân tay',face:'Nhận diện khuôn mặt',silicone:'Silicone',polycarbonate:'Polycarbonate',aluminum:'Hợp kim nhôm','nylon braided':'Dây bện dù'};
  const rows=Object.entries(product.attributes || {}).filter(([key])=>key!=='workstation').map(([key,value])=>[
    labels[key] || key,(Array.isArray(value)?value:[value]).map(v=>values[v] || String(v)).join(', ')]);
  const model=variant.specifications.find(s=>s.key==='MODEL' && s.value?.trim());
  const release=variant.specifications.find(s=>s.key==='RELEASE_DATE' && s.value?.trim());
  if(model)rows.unshift(['Model',model.value]);
  if(release)rows.push(['Ngày ra mắt',release.value]);
  return rows;
}
export function highlights(variant) {
  const priorities=variant.product.category==='Peripheral'?['DISPLAY_SIZE','DISPLAY_RESOLUTION','REFRESH_RATE','PANEL_TYPE','CONNECTOR','PORTS']:['CPU','SOC','RAM','STORAGE','DISPLAY_SIZE','BATTERY'];
  return priorities.map(key=>variant.specifications.find(s=>s.key===key && s.value?.trim())).filter(Boolean).slice(0,4);
}
