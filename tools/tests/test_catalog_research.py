from pathlib import Path
import importlib.util,unittest,urllib.error
from email.message import Message

spec=importlib.util.spec_from_file_location('catalog_research',Path(__file__).resolve().parents[1]/'catalog_research.py')
research=importlib.util.module_from_spec(spec);spec.loader.exec_module(research)


class CatalogResearchTest(unittest.TestCase):
    def test_commons_429_stops_remaining_requests_and_preserves_retry_after(self):
        calls=[];headers=Message();headers['Retry-After']='120'
        def rate_limited(url):
            calls.append(url);raise urllib.error.HTTPError(url,429,'Limited',headers,None)
        rows=research.discover(['one','two','three'],fetch=rate_limited,delay=0)
        self.assertEqual(len(calls),1)
        self.assertEqual(rows[0]['retryAfter'],'120')
        self.assertEqual([r['status'] for r in rows],['RATE_LIMITED','NOT_ATTEMPTED_RATE_LIMIT','NOT_ATTEMPTED_RATE_LIMIT'])

    def test_successful_empty_metadata_is_not_a_picture_or_approval(self):
        rows=research.discover(['specific model'],fetch=lambda url:({'query':{}},b'{}'),delay=0)
        self.assertEqual(rows,[dict(query='specific model',status='OK',pages=[])])


if __name__=='__main__':unittest.main()
