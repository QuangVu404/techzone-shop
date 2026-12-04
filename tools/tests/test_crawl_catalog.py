"""Unit tests for the crawled catalog feed, approval manifest, image manifest, and parser helpers."""
import hashlib
import json
from pathlib import Path
import sys
import unittest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'tools'))
import crawl_catalog  # noqa: E402


class TestCrawlCatalog(unittest.TestCase):
    def test_hash_pinned_photo_fixture_has_exact_approved_bytes(self):
        raw=(ROOT / 'docs/evaluation/image-demo-feed-v1.json').read_bytes()
        approval=json.loads((ROOT / 'docs/evaluation/image-demo-approval-v1.json').read_text('utf8'))
        self.assertEqual(hashlib.sha256(raw).hexdigest(),approval['contentHash'])
        self.assertNotIn(b'\r\n',raw)

    def test_unit_parsers_normalize_capacities_display_and_weights(self):
        self.assertEqual(crawl_catalog.parse_capacity_gb('16 GB DDR5'), '16')
        self.assertEqual(crawl_catalog.parse_capacity_gb('1 TB SSD NVMe'), '1000')
        self.assertEqual(crawl_catalog.parse_display_inch('14.0 inch'), '14')
        self.assertEqual(crawl_catalog.parse_display_inch('6.67"'), '6.67')
        self.assertEqual(crawl_catalog.parse_resolution('WQXGA (2560 x 1600)'), '2560x1600')
        self.assertEqual(crawl_catalog.parse_weight_grams('Nặng 1.45 kg'), '1450')
        self.assertEqual(crawl_catalog.parse_weight_grams('Khối lượng 195g'), '195')
        self.assertEqual(crawl_catalog.parse_hz('Tần số quét 144 Hz'), '144')
        self.assertEqual(crawl_catalog.parse_ms('1 ms (GTG)'), '1')

    def test_crawled_snapshot_and_manifests_are_complete_and_consistent(self):
        snapshot_path = ROOT / 'data/catalog/techzone-crawled-v1-snapshot.json'
        approval_path = ROOT / 'data/demo/techzone-crawled-v1-approval.json'
        image_manifest_path = ROOT / 'data/demo/crawled-image-manifest.json'
        image_dir = ROOT / 'data/demo/crawled-images'

        raw_snapshot = snapshot_path.read_bytes()
        snapshot = json.loads(raw_snapshot)
        approval = json.loads(approval_path.read_text('utf8'))
        image_manifest = json.loads(image_manifest_path.read_text('utf8'))

        self.assertEqual(snapshot['schemaVersion'], '1')
        self.assertEqual(snapshot['sourceKey'], 'TECHZONE_TGDD_V1')
        self.assertEqual(approval['sourceKey'], 'TECHZONE_TGDD_V1')
        self.assertEqual(approval['contentHash'], hashlib.sha256(raw_snapshot).hexdigest())
        self.assertEqual(approval['purpose'], 'SYNTHETIC_TEST')

        items = snapshot['items']
        self.assertGreaterEqual(len(items), 200)
        self.assertEqual(len(items), len(approval['approvals']))

        categories = {it['category'] for it in items}
        self.assertEqual(categories, {'Computer', 'Smartphone', 'Peripheral', 'MobileAccessory'})

        skus = {it['sku'] for it in items}
        self.assertEqual(len(skus), len(items))

        bound_skus = set()
        seen_sha = set()
        for img in image_manifest['images']:
            self.assertEqual(img['licenseCode'], 'SOURCE-REFERENCE')
            digest = img['expectedSha256']
            self.assertNotIn(digest, seen_sha)
            seen_sha.add(digest)
            jpg = image_dir / (digest + '.jpg')
            self.assertTrue(jpg.is_file(), f'Missing staged raster {jpg}')
            self.assertEqual(hashlib.sha256(jpg.read_bytes()).hexdigest(), digest)
            for b in img['bindings']:
                bound_skus.add(b['targetSku'])

        self.assertTrue(skus.issubset(bound_skus))


if __name__ == '__main__':
    unittest.main()
