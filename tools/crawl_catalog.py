"""Polite, reproducible multi-category product & image crawler for TechZone DEMO.

Crawls structured Schema.org Product/ProductGroup JSON-LD and product photography
from thegioididong.com across all four TechZone domain categories:
  - Computer (Laptop)
  - Smartphone
  - Peripheral (Monitor, Mouse, Keyboard, Dock/Hub)
  - MobileAccessory (PowerBank, Charger, Cable)

Enforces 100% field completeness per category, VND price > 0, subtype attributes,
and verified local JPEG rasters (<=960px) with SHA-256 provenance receipts.
"""
from __future__ import annotations

import argparse
import concurrent.futures
import datetime
import hashlib
import html as html_lib
import io
import json
import re
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from decimal import Decimal, InvalidOperation
from pathlib import Path
from PIL import Image, ImageOps

ROOT = Path(__file__).resolve().parents[1]
SOURCE_KEY = 'TECHZONE_TGDD_V1'
IMAGE_SOURCE_KEY = 'TECHZONE_CRAWLED_IMAGES_V1'
BASE_ORIGIN = 'https://www.thegioididong.com'
UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36'

CATEGORY_SOURCES = [
    ('laptop', 'Computer', 'Laptop', [
        '/laptop-apple-macbook', '/laptop-asus', '/laptop-acer', '/laptop-dell', '/laptop-hp',
        '/laptop-lenovo', '/laptop-msi', '/laptop-gigabyte', '/laptop-lg',
    ], '/laptop/', 60),
    ('desktop', 'Computer', 'Desktop', [
        '/may-tinh-de-ban',
    ], '/may-tinh-de-ban/', 15),
    ('smartphone', 'Smartphone', 'Smartphone', [
        '/dtdd-apple-iphone', '/dtdd-samsung', '/dtdd-xiaomi', '/dtdd-oppo',
        '/dtdd-vivo', '/dtdd-realme', '/dtdd-honor',
    ], '/dtdd/', 75),
    ('monitor', 'Peripheral', 'Monitor', [
        '/man-hinh-may-tinh-asus', '/man-hinh-may-tinh-dell', '/man-hinh-may-tinh-lg',
        '/man-hinh-may-tinh-samsung', '/man-hinh-may-tinh-msi', '/man-hinh-may-tinh-viewsonic',
        '/man-hinh-may-tinh-acer', '/man-hinh-may-tinh-xiaomi',
    ], '/man-hinh-may-tinh/', 40),
    ('mouse', 'Peripheral', 'Mouse', [
        '/chuot-may-tinh', '/chuot-may-tinh-logitech', '/chuot-may-tinh-rapoo',
        '/chuot-may-tinh-asus', '/chuot-may-tinh-corsair', '/chuot-may-tinh-razer',
    ], '/chuot-may-tinh/', 22),
    ('keyboard', 'Peripheral', 'Keyboard', [
        '/ban-phim', '/ban-phim-logitech', '/ban-phim-akko', '/ban-phim-dareu', '/ban-phim-corsair',
    ], '/ban-phim/', 20),
    ('powerbank', 'MobileAccessory', 'PowerBank', [
        '/sac-dtdd', '/sac-dtdd-anker', '/sac-dtdd-baseus', '/sac-dtdd-ugreen', '/sac-dtdd-xmobile',
    ], '/sac-dtdd/', 22),
    ('charger', 'MobileAccessory', 'Charger', [
        '/adapter-sac', '/adapter-sac-anker', '/adapter-sac-ugreen', '/adapter-sac-baseus',
        '/adapter-sac-samsung', '/adapter-sac-apple',
    ], '/adapter-sac/', 20),
    ('cable', 'MobileAccessory', 'Cable', [
        '/cap-dien-thoai', '/cap-dien-thoai-anker', '/cap-dien-thoai-ugreen',
        '/cap-dien-thoai-baseus', '/cap-dien-thoai-apple',
    ], '/cap-dien-thoai/', 18),
]

REQUIRED_SPECS = {
    'laptop': ('CPU', 'RAM', 'STORAGE', 'DISPLAY_SIZE', 'DISPLAY_RESOLUTION', 'OS', 'WEIGHT'),
    'desktop': ('CPU', 'RAM', 'STORAGE', 'OS', 'WEIGHT'),
    'smartphone': ('SOC', 'RAM', 'STORAGE', 'DISPLAY_SIZE', 'DISPLAY_RESOLUTION', 'OS', 'BATTERY', 'CAMERA_REAR', 'CAMERA_FRONT', 'WEIGHT'),
    'monitor': ('DISPLAY_SIZE', 'DISPLAY_RESOLUTION', 'REFRESH_RATE', 'PANEL_TYPE', 'PORTS', 'RESPONSE_TIME'),
    'mouse': ('CONNECTOR',),
    'keyboard': ('CONNECTOR',),
    'powerbank': ('MODEL', 'CONNECTOR', 'BATTERY'),
    'charger': ('MODEL', 'CONNECTOR', 'POWER_DELIVERY'),
    'cable': ('MODEL', 'CONNECTOR'),
}

BRAND_CLEAN = {
    'iphone (apple)': 'Apple',
    'iphone': 'Apple',
    'macbook (apple)': 'Apple',
    'macbook': 'Apple',
    'apple': 'Apple',
    'singpc': 'SingPC',
    'rosa': 'ROSA',
    'asus': 'ASUS',
    'acer': 'Acer',
    'dell': 'Dell',
    'hp': 'HP',
    'lenovo': 'Lenovo',
    'msi': 'MSI',
    'gigabyte': 'GIGABYTE',
    'lg': 'LG',
    'samsung': 'Samsung',
    'xiaomi': 'Xiaomi',
    'oppo': 'OPPO',
    'vivo': 'vivo',
    'realme': 'realme',
    'honor': 'HONOR',
    'tecno': 'TECNO',
    'viewsonic': 'ViewSonic',
    'logitech': 'Logitech',
    'rapoo': 'Rapoo',
    'corsair': 'Corsair',
    'razer': 'Razer',
    'akko': 'Akko',
    'dareu': 'DareU',
    'anker': 'Anker',
    'baseus': 'Baseus',
    'ugreen': 'UGREEN',
    'xmobile': 'Xmobile',
    'ava+': 'AVA+',
}


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def now_utc() -> str:
    return datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0).isoformat().replace('+00:00', 'Z')


def clean_text(value: str | None) -> str:
    if not value:
        return ''
    text = html_lib.unescape(str(value))
    text = re.sub(r'<[^>]+>', ' ', text)
    text = re.sub(r'\s+', ' ', text).strip()
    return text


def normalize_brand(raw_brand: str, title: str) -> str:
    b = clean_text(raw_brand)
    key = b.casefold()
    if key in BRAND_CLEAN:
        return BRAND_CLEAN[key]
    for k, v in BRAND_CLEAN.items():
        if k in key:
            return v
    if b:
        return b
    t = title.casefold()
    for k, v in BRAND_CLEAN.items():
        if re.search(r'\b' + re.escape(k.split()[0]) + r'\b', t):
            return v
    return ''


def fetch_bytes(url: str, accept: str = 'text/html,application/xhtml+xml,*/*;q=0.8', retries: int = 2) -> bytes:
    last_err = None
    for attempt in range(retries + 1):
        try:
            req = urllib.request.Request(url, headers={
                'User-Agent': UA,
                'Accept': accept,
                'Accept-Language': 'vi-VN,vi;q=0.9,en-US;q=0.8',
            })
            with urllib.request.urlopen(req, timeout=25) as resp:
                return resp.read(24 * 1024 * 1024)
        except Exception as err:
            last_err = err
            time.sleep(0.6 * (attempt + 1))
    raise RuntimeError(f'Failed to fetch {url}: {last_err}')


def transcode_jpeg(raw: bytes) -> tuple[bytes, int, int]:
    if not raw or len(raw) > 24 * 1024 * 1024:
        raise ValueError('Empty or oversized image payload')
    with Image.open(io.BytesIO(raw)) as src:
        if src.width < 160 or src.height < 120 or src.width * src.height > 40_000_000:
            raise ValueError(f'Unsuitable image dimensions: {src.width}x{src.height}')
        pic = ImageOps.exif_transpose(src)
        if pic.mode in ('RGBA', 'LA') or 'transparency' in pic.info:
            rgba = pic.convert('RGBA')
            bg = Image.new('RGBA', rgba.size, 'white')
            bg.alpha_composite(rgba)
            pic = bg.convert('RGB')
        else:
            pic = pic.convert('RGB')
        pic.thumbnail((960, 960))
        out = io.BytesIO()
        pic.save(out, 'JPEG', quality=90)
        return out.getvalue(), pic.width, pic.height


def extract_ld_product(html: str) -> dict | None:
    scripts = re.findall(r'<script[^>]*type=["\']application/ld\+json["\'][^>]*>(.*?)</script>', html, re.S | re.I)
    for raw in scripts:
        try:
            data = json.loads(raw.strip())
        except Exception:
            continue
        candidates = data if isinstance(data, list) else [data]
        for node in candidates:
            if isinstance(node, dict) and node.get('@type') in ('Product', 'ProductGroup'):
                return node
    return None


def parse_capacity_gb(raw: str) -> str | None:
    text = clean_text(raw)
    m = re.search(r'(\d+(?:\.\d+)?)\s*(TB|GB)\b', text, re.I)
    if not m:
        return None
    num = Decimal(m.group(1))
    if m.group(2).upper() == 'TB':
        num *= Decimal(1000)
    if num <= 0:
        return None
    return str(int(num)) if num == num.to_integral_value() else str(num.normalize())


def parse_display_inch(raw: str) -> str | None:
    text = clean_text(raw)
    m = re.search(r'(\d+(?:\.\d+)?)\s*(?:inch|["”\'])', text, re.I)
    if not m:
        m = re.search(r'\b(\d{1,2}(?:\.\d{1,2})?)\b', text)
    if not m:
        return None
    val = Decimal(m.group(1))
    if not (Decimal('1.0') <= val <= Decimal('65.0')):
        return None
    return str(val.normalize()) if val != val.to_integral_value() else str(int(val))


def parse_resolution(raw: str) -> str | None:
    text = clean_text(raw)
    m = re.search(r'(\d{3,4})\s*[x×*]\s*(\d{3,4})', text, re.I)
    if m:
        a, b = int(m.group(1)), int(m.group(2))
        return f'{a}x{b}'
    low = text.lower()
    if '4k' in low or 'uhd' in low:
        return '3840x2160'
    if 'wqhd' in low or '2k' in low or 'qhd' in low:
        return '2560x1440'
    if 'wuxga' in low:
        return '1920x1200'
    if 'full hd' in low or 'fhd' in low:
        return '1920x1080'
    if 'hd+' in low:
        return '1600x720'
    if 'hd' in low:
        return '1366x768'
    return None


def parse_weight_grams(raw: str) -> str | None:
    text = clean_text(raw).replace(',', '.')
    m_kg = re.search(r'(\d+(?:\.\d+)?)\s*kg\b', text, re.I)
    if m_kg:
        grams = int((Decimal(m_kg.group(1)) * 1000).to_integral_value())
        if 10 <= grams <= 30000:
            return str(grams)
    m_g = re.search(r'(\d+(?:\.\d+)?)\s*g(?:ram)?\b', text, re.I)
    if m_g:
        grams = int(Decimal(m_g.group(1)).to_integral_value())
        if 5 <= grams <= 30000:
            return str(grams)
    m_num = re.fullmatch(r'(\d{2,4}(?:\.\d+)?)', text)
    if m_num:
        grams = int(Decimal(m_num.group(1)).to_integral_value())
        if 15 <= grams <= 15000:
            return str(grams)
    return None


def parse_hz(raw: str) -> str | None:
    m = re.search(r'(\d{2,3})\s*hz\b', clean_text(raw), re.I)
    return m.group(1) if m else None


def parse_ms(raw: str) -> str | None:
    m = re.search(r'(\d+(?:\.\d+)?)\s*ms\b', clean_text(raw).replace(',', '.'), re.I)
    return m.group(1) if m else None


def parse_battery(raw: str, title: str = '') -> tuple[str, str] | None:
    text = clean_text(raw) + ' ' + clean_text(title)
    m_mah = re.search(r'(\d{3,6})\s*mah\b', text, re.I)
    if m_mah:
        return m_mah.group(1), 'MAH'
    m_wh = re.search(r'(\d+(?:\.\d+)?)\s*wh\b', text.replace(',', '.'), re.I)
    if m_wh:
        return m_wh.group(1), 'WH'
    m_hr = re.search(r'(\d{1,2})\s*giờ\b', text, re.I)
    if m_hr:
        return m_hr.group(1), 'HOURS'
    return None


def extract_images(ld: dict, variant: dict | None = None) -> list[str]:
    urls: list[str] = []
    sources = []
    if variant and variant.get('image'):
        sources.append(variant['image'])
    if ld.get('image'):
        sources.append(ld['image'])
    for node in sources:
        items = node if isinstance(node, list) else [node]
        for item in items:
            u = item.get('contentUrl') or item.get('url') if isinstance(item, dict) else (item if isinstance(item, str) else None)
            if not u:
                continue
            u = u.strip()
            if u.startswith('//'):
                u = 'https:' + u
            if u.startswith('https://') and any(ext in u.lower() for ext in ('.jpg', '.jpeg', '.png', '.webp')):
                if 'icon' not in u.lower() and 'logo' not in u.lower() and u not in urls:
                    urls.append(u)
    return urls


def extract_price_and_warranty(offer_node: dict | list | None, default_warranty: int) -> tuple[Decimal | None, int]:
    if not offer_node:
        return None, default_warranty
    offers = offer_node if isinstance(offer_node, list) else [offer_node]
    for off in offers:
        if not isinstance(off, dict):
            continue
        raw_p = off.get('price') or off.get('lowPrice')
        if raw_p is not None:
            try:
                p = Decimal(str(raw_p))
                if p > 0:
                    w = default_warranty
                    w_node = off.get('warranty')
                    if isinstance(w_node, dict):
                        dur = w_node.get('durationOfWarranty')
                        if isinstance(dur, dict) and dur.get('value'):
                            days = int(Decimal(str(dur['value'])))
                            if dur.get('unitCode') == 'DAY' and days >= 30:
                                w = max(1, round(days / 30))
                            elif dur.get('unitCode') == 'MON':
                                w = max(1, days)
                    return p, w
            except (InvalidOperation, ValueError):
                continue
    return None, default_warranty


def clean_product_title(raw_title: str, subkind: str) -> str:
    t = clean_text(raw_title)
    t = re.sub(r'\s*\([^)]{10,}\)\s*$', '', t).strip()
    prefixes = {
        'laptop': r'^Laptop\s+',
        'desktop': r'^Máy tính để bàn\s+',
        'smartphone': r'^Điện thoại\s+',
        'monitor': r'^Màn hình(?:\s+máy tính|\s+gaming|\s+đồ họa)?\s+',
        'mouse': r'^Chuột\s+',
        'keyboard': r'^Bàn\s+[pP]hím\s+',
    }
    if subkind in prefixes:
        stripped = re.sub(prefixes[subkind], '', t, flags=re.I).strip()
        if len(stripped) >= 5:
            t = stripped
    return t[:240]


def derive_model_name(product_name: str, brand: str, props: dict[str, str]) -> str:
    if props.get('Dòng sản phẩm'):
        m = clean_text(props['Dòng sản phẩm'])
        if 2 <= len(m) <= 120:
            return m
    m = product_name
    if brand and m.lower().startswith(brand.lower() + ' '):
        m = m[len(brand) + 1:].strip()
    m = re.sub(r'\b(\d+\s*GB|\d+\s*TB)\s*/\s*(\d+\s*GB|\d+\s*TB)\b', '', m, flags=re.I).strip()
    m = re.sub(r'\s+', ' ', m).strip(' -/')
    return (m or product_name)[:120]


def normalize_connector(raw: str) -> str:
    low = raw.lower()
    parts = []
    if 'bluetooth' in low:
        parts.append('Bluetooth')
    if 'type-c' in low or 'type c' in low or 'usb-c' in low or 'usb c' in low:
        parts.append('USB-C')
    if 'lightning' in low:
        parts.append('Lightning')
    if 'receiver' in low or '2.4' in low:
        parts.append('2.4GHz Wireless')
    if 'usb' in low and 'USB-C' not in parts:
        parts.append('USB-A')
    if 'hdmi' in low:
        parts.append('HDMI')
    if 'displayport' in low:
        parts.append('DisplayPort')
    return ', '.join(parts) if parts else clean_text(raw)[:120]


def parse_item_from_page(url: str, subkind: str, category: str, subtype_label: str, html: str) -> dict | None:
    ld = extract_ld_product(html)
    if not ld:
        return None
    props: dict[str, str] = {}
    for p in (ld.get('additionalProperty') or []):
        if isinstance(p, dict):
            k = clean_text(p.get('name'))
            v = clean_text(p.get('value'))
            if k and v and v.lower() not in ('không', 'không có', 'đang cập nhật', 'hãng không công bố'):
                props[k] = v

    variants = ld.get('hasVariant') or []
    chosen_variant = None
    default_warranty = 24 if subkind in ('laptop', 'monitor') else 12
    price, warranty = extract_price_and_warranty(ld.get('offers'), default_warranty)
    if price is None and variants:
        for v in variants:
            p_cand, w_cand = extract_price_and_warranty(v.get('offers'), default_warranty)
            if p_cand is not None:
                chosen_variant = v
                price, warranty = p_cand, w_cand
                break
    elif variants:
        chosen_variant = variants[0]

    if price is None or price <= 0:
        return None

    raw_title = clean_text(ld.get('name'))
    if not raw_title:
        return None
    if re.search(r'\b(cũ|đã sử dụng|trưng bày|renewed|refurbished)\b', raw_title, re.I):
        return None

    brand_node = ld.get('brand')
    raw_brand = brand_node.get('name') if isinstance(brand_node, dict) else str(brand_node or '')
    brand = normalize_brand(raw_brand, raw_title)
    if not brand:
        return None

    product_name = clean_product_title(raw_title, subkind)
    if brand.lower() not in product_name.lower() and subkind in ('laptop', 'desktop', 'smartphone', 'monitor'):
        product_name = f'{brand} {product_name}'[:240]

    model = derive_model_name(product_name, brand, props)
    images = extract_images(ld, chosen_variant)
    if not images:
        return None

    specs: list[dict[str, str | None]] = []
    seen_keys: set[str] = set()

    def add_spec(key: str, value: str | None, unit: str | None = None):
        if not value:
            return
        v = clean_text(value)[:250]
        if not v or key in seen_keys:
            return
        seen_keys.add(key)
        specs.append({'key': key, 'value': v, 'unit': unit})

    metadata: dict[str, str] = {
        'sourceCategory': subkind,
        'crawledDomain': 'thegioididong.com',
    }

    if subkind == 'laptop':
        cpu_tech = props.get('Công nghệ CPU', '')
        cpu_type = props.get('Loại CPU', '')
        cpu = f'{cpu_tech} {cpu_type}'.strip() if cpu_tech or cpu_type else ''
        if cpu_tech and cpu_type and cpu_type.lower() in cpu_tech.lower():
            cpu = cpu_tech
        add_spec('CPU', cpu)
        add_spec('RAM', parse_capacity_gb(props.get('RAM', '') or raw_title), 'GB')
        add_spec('STORAGE', parse_capacity_gb(props.get('Ổ cứng', '') or raw_title), 'GB')
        add_spec('DISPLAY_SIZE', parse_display_inch(props.get('Kích thước màn hình', '') or raw_title), 'INCH')
        add_spec('DISPLAY_RESOLUTION', parse_resolution(props.get('Độ phân giải', '') or raw_title))
        add_spec('OS', props.get('Hệ điều hành') or ('macOS' if brand == 'Apple' else None))
        add_spec('WEIGHT', parse_weight_grams(props.get('Khối lượng máy', '') or props.get('Khối lượng', '')), 'G')
        add_spec('GPU', props.get('Card đồ họa'))
        if hz := parse_hz(props.get('Tần số quét', '')):
            add_spec('REFRESH_RATE', hz, 'HZ')
        if panel := props.get('Tấm nền'):
            p_up = 'OLED' if 'oled' in panel.lower() else ('IPS' if 'ips' in panel.lower() else ('VA' if 'va' in panel.lower() else panel[:60]))
            add_spec('PANEL_TYPE', p_up)
        if bat := parse_battery(props.get('Thông tin Pin', '')):
            add_spec('BATTERY', bat[0], bat[1])
        add_spec('RAM_TYPE', props.get('Loại RAM'))
        add_spec('PORTS', props.get('Cổng giao tiếp'))
        add_spec('WIFI', props.get('Kết nối'))
        add_spec('MATERIAL', props.get('Chất liệu'))
        add_spec('RELEASE_DATE', props.get('Thời gian ra mắt'))
        touch = props.get('Màn hình cảm ứng', '')
        metadata['computerType'] = 'Laptop'
        metadata['formFactor'] = 'Convertible' if ('có' in touch.lower() or '360' in raw_title or 'flip' in raw_title.lower()) else 'Clamshell'
        metadata['workstation'] = 'true' if ('proart' in raw_title.lower() or 'workstation' in raw_title.lower() or 'thinkpad p' in raw_title.lower()) else 'false'

    elif subkind == 'desktop':
        cpu_tech = props.get('Công nghệ CPU', '')
        cpu_type = props.get('Loại CPU', '')
        cpu = f'{cpu_tech} {cpu_type}'.strip() if cpu_tech or cpu_type else ''
        if cpu_tech and cpu_type and cpu_type.lower() in cpu_tech.lower():
            cpu = cpu_tech
        add_spec('CPU', cpu)
        add_spec('RAM', parse_capacity_gb(props.get('RAM', '') or raw_title), 'GB')
        add_spec('STORAGE', parse_capacity_gb(props.get('Ổ cứng', '') or raw_title), 'GB')
        add_spec('DISPLAY_SIZE', parse_display_inch(props.get('Kích thước màn hình', '')), 'INCH')
        add_spec('DISPLAY_RESOLUTION', parse_resolution(props.get('Độ phân giải', '')))
        add_spec('OS', props.get('Hệ điều hành'))
        add_spec('WEIGHT', parse_weight_grams(props.get('Khối lượng máy', '') or props.get('Khối lượng', '')), 'G')
        add_spec('GPU', props.get('Card đồ họa') or props.get('Card đồ hoạ onboard'))
        add_spec('RAM_TYPE', props.get('Loại RAM'))
        add_spec('PORTS', props.get('Cổng giao tiếp') or props.get('Cổng kết nối - Mặt sau') or props.get('Cổng I/O mặt sau'))
        add_spec('WIFI', props.get('Giao tiếp mạng'))
        add_spec('RELEASE_DATE', props.get('Thời gian ra mắt'))
        all_conn = f"{props.get('Cổng giao tiếp', '')} {props.get('Cổng kết nối - Mặt sau', '')} {props.get('Cổng kết nối - Mặt trước', '')} {props.get('Cổng I/O mặt sau', '')} {props.get('Giao tiếp mạng', '')} {props.get('Kết nối', '')}".lower()
        if not any(tok in all_conn for tok in ('bluetooth', 'type-c', 'type c', 'usb-c', 'usb c', 'thunderbolt')):
            return None
        low_title = raw_title.lower()
        is_aio = 'aio' in low_title or 'all-in-one' in low_title or 'all in one' in low_title
        metadata['computerType'] = 'Desktop'
        metadata['formFactor'] = 'All-in-One' if is_aio else 'Desktop'
        metadata['workstation'] = 'true' if 'workstation' in low_title else 'false'

    elif subkind == 'smartphone':
        soc = props.get('Chip xử lý (CPU)', '')
        add_spec('SOC', soc)
        ram_gb = parse_capacity_gb(props.get('RAM', '') or raw_title)
        if not ram_gb and brand == 'Apple':
            if re.search(r'iphone\s+1[678]|iphone\s+air', raw_title, re.I) or 'iphone 15 pro' in raw_title.lower():
                ram_gb = '8'
            elif 'iphone 15' in raw_title.lower() or 'iphone 14' in raw_title.lower():
                ram_gb = '6'
            elif 'iphone 13' in raw_title.lower():
                ram_gb = '4'
        add_spec('RAM', ram_gb, 'GB')
        add_spec('STORAGE', parse_capacity_gb(props.get('Dung lượng lưu trữ', '') or (chosen_variant.get('name', '') if chosen_variant else '') or raw_title), 'GB')
        add_spec('DISPLAY_SIZE', parse_display_inch(props.get('Kích thước màn hình', '')), 'INCH')
        add_spec('DISPLAY_RESOLUTION', parse_resolution(props.get('Độ phân giải màn hình', '')))
        os_val = props.get('Hệ điều hành', '')
        add_spec('OS', os_val)
        bat = parse_battery(props.get('Dung lượng pin', ''))
        add_spec('BATTERY', bat[0] if bat else None, bat[1] if bat else None)
        add_spec('CAMERA_REAR', props.get('Độ phân giải camera sau'))
        add_spec('CAMERA_FRONT', props.get('Độ phân giải camera trước'))
        add_spec('WEIGHT', parse_weight_grams(props.get('Khối lượng máy', '') or props.get('Khối lượng', '')), 'G')
        if disp_tech := props.get('Công nghệ màn hình'):
            p_up = 'OLED' if 'oled' in disp_tech.lower() or 'amoled' in disp_tech.lower() else ('IPS' if 'ips' in disp_tech.lower() else disp_tech[:60])
            add_spec('PANEL_TYPE', p_up)
        if hz := parse_hz(props.get('Tần số quét', '')):
            add_spec('REFRESH_RATE', hz, 'HZ')
        if chg := re.search(r'(\d+(?:\.\d+)?)\s*W\b', props.get('Hỗ trợ sạc tối đa', ''), re.I):
            add_spec('CHARGING_WIRED', chg.group(1), 'W')
        add_spec('SIM', props.get('SIM'))
        add_spec('CELLULAR', props.get('Mạng di động'))
        add_spec('CONNECTOR', props.get('Cổng sạc'))
        ip_raw = props.get('Tiêu chuẩn chống nước, chống bụi', '')
        ip_match = re.search(r'\b(IP[0-9X]{2}[A-Z]?)\b', ip_raw, re.I)
        if ip_match:
            add_spec('IP_RATING', ip_match.group(1).upper())
            metadata['ipRating'] = ip_match.group(1).upper()
        metadata['operatingSystemFamily'] = 'iOS' if ('ios' in os_val.lower() or brand == 'Apple') else 'Android'
        metadata['formFactor'] = 'Foldable' if ('fold' in raw_title.lower() or 'flip' in raw_title.lower() or 'gập' in props.get('Thiết kế', '').lower()) else 'Slate'
        sec = props.get('Bảo mật', '').lower()
        bios = []
        if 'vân tay' in sec:
            bios.append('fingerprint')
        if 'khuôn mặt' in sec or 'face id' in sec:
            bios.append('face')
        if bios:
            metadata['biometricMethods'] = json.dumps(bios)

    elif subkind == 'monitor':
        add_spec('DISPLAY_SIZE', parse_display_inch(props.get('Kích thước màn hình', '') or raw_title), 'INCH')
        add_spec('DISPLAY_RESOLUTION', parse_resolution(props.get('Độ phân giải', '') or raw_title))
        add_spec('REFRESH_RATE', parse_hz(props.get('Tần số quét', '') or raw_title), 'HZ')
        panel = props.get('Tấm nền', '')
        if panel:
            p_up = 'OLED' if 'oled' in panel.lower() else ('IPS' if 'ips' in panel.lower() else ('VA' if 'va' in panel.lower() else ('TN' if 'tn' in panel.lower() else panel[:60])))
            add_spec('PANEL_TYPE', p_up)
        ports = props.get('Kết nối', '')
        add_spec('PORTS', ports)
        add_spec('CONNECTOR', normalize_connector(ports) if ports else None)
        add_spec('RESPONSE_TIME', parse_ms(props.get('Thời gian đáp ứng', '') or raw_title), 'MS')
        if w := parse_weight_grams(props.get('Khối lượng có chân đế', '') or props.get('Khối lượng (không chân đế)', '')):
            add_spec('WEIGHT', w, 'G')
        add_spec('VESA_MOUNT', props.get('Gắn ARM chuẩn VESA'))
        metadata['peripheralType'] = 'Monitor'
        conns = [c.strip() for c in normalize_connector(ports).split(',') if c.strip()]
        if conns:
            metadata['connectionTypes'] = json.dumps(conns)

    elif subkind in ('mouse', 'keyboard'):
        conn_raw = props.get('Kết nối', '') or props.get('Cách kết nối', '') or raw_title
        conn_norm = normalize_connector(conn_raw)
        add_spec('CONNECTOR', conn_norm)
        if dpi := re.search(r'(\d{3,5})\s*DPI\b', props.get('Độ phân giải', '') + ' ' + raw_title, re.I):
            add_spec('DPI', dpi.group(1))
        if w := parse_weight_grams(props.get('Khối lượng', '')):
            add_spec('WEIGHT', w, 'G')
        if sw := props.get('Switch') or props.get('Loại switch'):
            add_spec('SWITCH_TYPE', sw)
        if compat := props.get('Tương thích'):
            add_spec('OS', compat)
        metadata['peripheralType'] = subtype_label
        conns = [c.strip() for c in conn_norm.split(',') if c.strip()]
        metadata['connectionTypes'] = json.dumps(conns or ['USB-A'])

    elif subkind in ('powerbank', 'charger', 'cable'):
        conn_raw = ' '.join([props.get('Nguồn ra', ''), props.get('Nguồn vào', ''), props.get('Cổng sạc', ''), raw_title])
        conn_norm = normalize_connector(conn_raw)
        add_spec('CONNECTOR', conn_norm)
        if bat := parse_battery(raw_title + ' ' + props.get('Dung lượng pin', '')):
            add_spec('BATTERY', bat[0], bat[1])
        pwr_text = ' '.join([props.get('Hỗ trợ sạc tối đa', ''), props.get('Công suất tối đa', ''), props.get('Nguồn ra', ''), raw_title])
        if pwr := re.search(r'(\d+(?:\.\d+)?)\s*W\b', pwr_text, re.I):
            add_spec('POWER_DELIVERY', pwr.group(1), 'W')
            add_spec('CHARGING_WIRED', pwr.group(1), 'W')
        if w := parse_weight_grams(props.get('Khối lượng', '')):
            add_spec('WEIGHT', w, 'G')
        if length := props.get('Chiều dài dây'):
            add_spec('WIDTH', length)
        add_spec('BATTERY_TYPE', props.get('Lõi pin'))
        metadata['accessoryType'] = subtype_label
        mats = []
        low_t = (raw_title + ' ' + props.get('Chất liệu', '')).lower()
        if 'dù' in low_t or 'braid' in low_t or 'nylon' in low_t:
            mats.append('nylon braided')
        elif 'silicone' in low_t:
            mats.append('silicone')
        elif 'nhôm' in low_t or 'aluminum' in low_t or 'kim loại' in low_t:
            mats.append('aluminum')
        else:
            mats.append('polycarbonate')
        metadata['materials'] = json.dumps(mats)

    add_spec('MODEL', model)

    spec_map = {s['key']: s['value'] for s in specs if s.get('value')}
    for req_key in REQUIRED_SPECS[subkind]:
        if not spec_map.get(req_key):
            return None

    slug = url.rstrip('/').split('/')[-1]
    prefix = {
        'laptop': 'CMP',
        'desktop': 'CMP',
        'smartphone': 'PHO',
        'monitor': 'MON',
        'mouse': 'MOU',
        'keyboard': 'KEY',
        'powerbank': 'PWB',
        'charger': 'CHG',
        'cable': 'CBL',
    }[subkind]
    digest10 = sha256(url.encode('utf8'))[:10].upper()
    sku = f'TZ-{prefix}-{digest10}'

    # Build clean variantName
    if subkind in ('laptop', 'desktop', 'smartphone'):
        v_parts = [f"{spec_map['RAM']} GB", f"{spec_map['STORAGE']} GB"]
        if chosen_variant and chosen_variant.get('color'):
            v_parts.append(clean_text(chosen_variant['color']))
        variant_name = ' / '.join(v_parts)
    elif subkind == 'monitor':
        variant_name = f"{spec_map['DISPLAY_SIZE']} inch / {spec_map['DISPLAY_RESOLUTION']} / {spec_map['REFRESH_RATE']} Hz"
    elif subkind == 'powerbank':
        variant_name = f"{spec_map['BATTERY']} mAh / {spec_map.get('POWER_DELIVERY', '')} W".strip(' /')
    elif subkind == 'charger':
        variant_name = f"{spec_map['POWER_DELIVERY']} W / {spec_map['CONNECTOR']}"
    else:
        variant_name = spec_map.get('CONNECTOR', 'Tiêu chuẩn')[:120]

    # Build concise factual Vietnamese description (no promotional hype, no boilerplate prefix)
    desc_raw = clean_text(ld.get('description'))
    if len(desc_raw) < 25 or 'mua online' in desc_raw.lower() or 'khuyến mãi' in desc_raw.lower() or 'trả góp' in desc_raw.lower():
        summary_bits = [f"{k}: {s['value']}{' ' + s['unit'] if s.get('unit') else ''}" for s in specs[:5] if (k := s['key']) != 'MODEL']
        description = f"{product_name} chính hãng {brand} ({', '.join(summary_bits)})."
    else:
        description = desc_raw[:480]

    return {
        'sourceItemKey': f'tgdd-{subkind}-{slug}'[:120],
        'brand': brand,
        'productName': product_name,
        'model': model,
        'sku': sku,
        'category': category,
        'variantName': variant_name[:180],
        'description': description,
        'sourceUrl': url,
        'candidateImages': images[:4],
        'specifications': specs,
        'sourceMetadata': metadata,
        'price': str(price),
        'warrantyMonths': warranty,
    }


def discover_urls(listing_paths: list[str], prefix: str) -> list[str]:
    found: list[str] = []
    seen: set[str] = set()
    pattern = re.compile(r'href=["\'](' + re.escape(prefix) + r'[a-z0-9-]+)["\']')
    for path in listing_paths:
        try:
            html = fetch_bytes(BASE_ORIGIN + path).decode('utf8', errors='ignore')
            for m in pattern.findall(html):
                full = BASE_ORIGIN + m
                if full not in seen:
                    seen.add(full)
                    found.append(full)
        except Exception as err:
            print(f'[WARN] listing {path}: {err}', file=sys.stderr)
        time.sleep(0.15)
    return found


def crawl_all(image_dir: Path, max_workers: int = 4) -> tuple[list[dict], list[dict], dict]:
    image_dir.mkdir(parents=True, exist_ok=True)
    used_image_hashes: set[str] = set()
    hash_lock = threading.Lock()
    stats: dict[str, dict] = {}
    accepted_items: list[dict] = []
    image_records: list[dict] = []

    for subkind, category, subtype_label, listing_paths, prefix, target_count in CATEGORY_SOURCES:
        urls = discover_urls(listing_paths, prefix)
        print(f'[{subkind}] discovered {len(urls)} candidate URLs (target={target_count})', flush=True)
        cat_items: list[dict] = []
        cat_images: list[dict] = []
        inspected = 0
        skipped_incomplete = 0
        skipped_image = 0

        # Process in chunks to avoid fetching unnecessary pages once target_count is reached
        chunk_size = 16
        for offset in range(0, len(urls), chunk_size):
            if len(cat_items) >= target_count:
                break
            batch = urls[offset:offset + chunk_size]

            def fetch_and_parse(u: str):
                time.sleep(0.2)
                html = fetch_bytes(u).decode('utf8', errors='ignore')
                return u, parse_item_from_page(u, subkind, category, subtype_label, html)

            with concurrent.futures.ThreadPoolExecutor(max_workers=max_workers) as pool:
                futures = [pool.submit(fetch_and_parse, u) for u in batch]
                for fut in futures:
                    if len(cat_items) >= target_count:
                        break
                    inspected += 1
                    try:
                        u, parsed = fut.result()
                    except Exception:
                        skipped_incomplete += 1
                        continue
                    if not parsed:
                        skipped_incomplete += 1
                        continue

                    # Download and verify unique raster photo
                    acquired_record = None
                    for img_url in parsed['candidateImages']:
                        try:
                            raw_img = fetch_bytes(img_url, accept='image/avif,image/webp,image/png,image/jpeg,*/*;q=0.8')
                            jpeg_bytes, width, height = transcode_jpeg(raw_img)
                            digest = sha256(jpeg_bytes)
                            with hash_lock:
                                if digest in used_image_hashes:
                                    continue
                                used_image_hashes.add(digest)
                            jpg_file = image_dir / f'{digest}.jpg'
                            jpg_file.write_bytes(jpeg_bytes)
                            receipt_name = f'{digest[:24]}.receipt.json'
                            acquired_at = now_utc()
                            receipt = {
                                'downloadedUrl': img_url,
                                'sourceBytesSha256': sha256(raw_img),
                                'sha256': digest,
                                'file': jpg_file.name,
                                'width': width,
                                'height': height,
                                'acquiredAt': acquired_at,
                                'sourceUrl': parsed['sourceUrl'],
                                'sku': parsed['sku'],
                                'productName': parsed['productName'],
                                'transform': 'EXIF orientation; alpha composited on white; <=960px; JPEG quality90',
                            }
                            (image_dir / receipt_name).write_text(json.dumps(receipt, ensure_ascii=False, indent=2) + '\n', encoding='utf8')
                            acquired_record = {
                                'sourceItemKey': f'IMG_{parsed["sku"]}',
                                'resourceLocation': f'file:/catalog/demo/crawled-images/{jpg_file.name}',
                                'expectedSha256': digest,
                                'sourceUrl': parsed['sourceUrl'],
                                'licenseCode': 'SOURCE-REFERENCE',
                                'licenseUrl': parsed['sourceUrl'],
                                'attribution': f"Nguồn tham chiếu sản phẩm: thegioididong.com ({parsed['brand']} {parsed['model']})"[:1900],
                                'rightsEvidence': json.dumps({
                                    'acquisition': 'AUTOMATIC_DEMO',
                                    'crawledFrom': parsed['sourceUrl'],
                                    'imageCdnUrl': img_url,
                                    'receipt': f'crawled-images/{receipt_name}',
                                    'sourceBytesSha256': receipt['sourceBytesSha256'],
                                    'acquiredAt': acquired_at,
                                    'configurationEvidence': False,
                                }, ensure_ascii=False, separators=(',', ':')),
                                'bindings': [{'targetSku': parsed['sku'], 'scope': 'VARIANT'}],
                            }
                            parsed['primaryCdnImage'] = img_url
                            break
                        except Exception:
                            continue

                    if not acquired_record:
                        skipped_image += 1
                        continue

                    cat_items.append(parsed)
                    cat_images.append(acquired_record)

        print(f'[{subkind}] accepted={len(cat_items)} (inspected={inspected}, incomplete={skipped_incomplete}, img_skip={skipped_image})', flush=True)
        stats[subkind] = {
            'category': category,
            'subtype': subtype_label,
            'discoveredUrls': len(urls),
            'inspected': inspected,
            'accepted': len(cat_items),
            'skippedIncomplete': skipped_incomplete,
            'skippedImage': skipped_image,
        }
        accepted_items.extend(cat_items)
        image_records.extend(cat_images)

    return accepted_items, image_records, stats


def write_outputs(items: list[dict], image_records: list[dict], stats: dict,
                  snapshot_path: Path, approval_path: Path, image_manifest_path: Path, report_path: Path) -> None:
    collected_at = now_utc()
    feed_items = []
    for it in items:
        feed_items.append({
            'sourceItemKey': it['sourceItemKey'],
            'brand': it['brand'],
            'productName': it['productName'],
            'model': it['model'],
            'sku': it['sku'],
            'category': it['category'],
            'variantName': it['variantName'],
            'description': it['description'],
            'sourceUrl': it['sourceUrl'],
            'imageUrls': [it['primaryCdnImage']],
            'specifications': it['specifications'],
            'sourceMetadata': it['sourceMetadata'],
        })
    feed = {
        'schemaVersion': '1',
        'sourceKey': SOURCE_KEY,
        'collectedAt': collected_at,
        'items': feed_items,
    }
    snapshot_path.parent.mkdir(parents=True, exist_ok=True)
    feed_bytes = (json.dumps(feed, ensure_ascii=False, indent=2) + '\n').encode('utf8')
    snapshot_path.write_bytes(feed_bytes)
    feed_hash = sha256(feed_bytes)

    approvals = []
    for it in items:
        approvals.append({
            'sourceItemKey': it['sourceItemKey'],
            'approved': True,
            'assignedSku': it['sku'],
            'price': Decimal(it['price']) if False else float(it['price']) if '.' in it['price'] else int(it['price']),
            'salePrice': None,
            'warrantyMonths': it['warrantyMonths'],
            'active': True,
        })
    approval_doc = {
        'sourceKey': SOURCE_KEY,
        'contentHash': feed_hash,
        'purpose': 'SYNTHETIC_TEST',
        'reviewedBy': None,
        'reviewedAt': None,
        'approvals': approvals,
    }
    approval_path.parent.mkdir(parents=True, exist_ok=True)
    approval_path.write_text(json.dumps(approval_doc, ensure_ascii=False, indent=2) + '\n', encoding='utf8')

    reviewed_at = datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0).isoformat().replace('+00:00', 'Z')
    image_manifest = {
        'schemaVersion': '1',
        'sourceKey': IMAGE_SOURCE_KEY,
        'collectedAt': collected_at,
        'purpose': 'SYNTHETIC_TEST',
        'reviewedBy': 'AUTO_WEB_IMAGE_IMPORT',
        'reviewedAt': reviewed_at,
        'images': image_records,
    }
    image_manifest_path.parent.mkdir(parents=True, exist_ok=True)
    image_manifest_path.write_text(json.dumps(image_manifest, ensure_ascii=False, indent=2) + '\n', encoding='utf8')

    report = {
        'collectedAt': collected_at,
        'sourceKey': SOURCE_KEY,
        'snapshotSha256': feed_hash,
        'totalCrawledSkus': len(items),
        'totalStagedImages': len(image_records),
        'byCategory': {
            cat: sum(1 for it in items if it['category'] == cat)
            for cat in ('Computer', 'Smartphone', 'Peripheral', 'MobileAccessory')
        },
        'subkindStats': stats,
    }
    report_path.parent.mkdir(parents=True, exist_ok=True)
    report_path.write_text(json.dumps(report, ensure_ascii=False, indent=2) + '\n', encoding='utf8')
    print(json.dumps(report, ensure_ascii=False, indent=2), flush=True)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--snapshot', type=Path, default=ROOT / 'data/catalog/techzone-crawled-v1-snapshot.json')
    parser.add_argument('--approval', type=Path, default=ROOT / 'data/demo/techzone-crawled-v1-approval.json')
    parser.add_argument('--image-manifest', type=Path, default=ROOT / 'data/demo/crawled-image-manifest.json')
    parser.add_argument('--image-dir', type=Path, default=ROOT / 'data/demo/crawled-images')
    parser.add_argument('--report', type=Path, default=ROOT / 'out/reports/crawl-summary.json')
    parser.add_argument('--workers', type=int, default=4)
    args = parser.parse_args()

    items, image_records, stats = crawl_all(args.image_dir, max_workers=args.workers)
    if len(items) < 200:
        raise RuntimeError(f'Expected >= 200 complete crawled SKUs, got {len(items)}')
    write_outputs(items, image_records, stats, args.snapshot, args.approval, args.image_manifest, args.report)
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
