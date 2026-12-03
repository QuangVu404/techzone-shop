"""Acquisition regressions: SSRF, media validation, immutable cache and rate limiting."""
from pathlib import Path
import io,json,tempfile,unittest,urllib.error
from unittest.mock import patch,Mock
from PIL import Image
import acquire_catalog as acquisition

class AcquisitionTest(unittest.TestCase):
    def setUp(self):acquisition._blocked.clear()
    def png(self):
        out=io.BytesIO();Image.new('RGBA',(1200,800),(0,0,255,80)).save(out,'PNG');return out.getvalue()
    def test_private_non_https_and_authenticated_sources_are_rejected(self):
        for value in ['http://example.org/a.jpg','file:/image.jpg','https://u:p@example.org/a.jpg']:
            with self.subTest(value=value),self.assertRaises(ValueError):acquisition.public_url(value)
        with patch.object(acquisition.socket,'getaddrinfo',return_value=[(2,1,6,'',('127.0.0.1',443))]):
            with self.assertRaisesRegex(ValueError,'Private'):acquisition.public_url('https://example.org/a.jpg')
    def test_transparent_large_photo_becomes_bounded_rgb_jpeg(self):
        data,width,height=acquisition.raster(self.png());self.assertEqual((width,height),(960,640))
        with Image.open(io.BytesIO(data)) as photo:self.assertEqual((photo.format,photo.mode),('JPEG','RGB'))
        for invalid in [b'',b'<html>Access denied</html>',b'x'*(acquisition.MAX_BYTES+1)]:
            with self.subTest(size=len(invalid)),self.assertRaises((OSError,ValueError)):acquisition.raster(invalid)
    def test_cached_photo_is_not_downloaded_again_and_corruption_is_rejected(self):
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp);url='https://cdn.example.org/product.png';candidate=dict(imageUrl=url,sourceUrl='https://example.org/product',title='Device')
            response=Mock();response.read.return_value=self.png();response.geturl.return_value=url
            context=Mock();context.__enter__=Mock(return_value=response);context.__exit__=Mock(return_value=False)
            opener=Mock();opener.open.return_value=context
            with patch.object(acquisition,'public_url',side_effect=lambda s:s),patch.object(acquisition.urllib.request,'build_opener',return_value=opener):
                first=acquisition.acquire(candidate,root);self.assertEqual(acquisition.acquire(candidate,root),first);self.assertEqual(opener.open.call_count,1)
                (root/first['file']).write_bytes(b'corrupt')
                with self.assertRaisesRegex(ValueError,'corrupt'):acquisition.acquire(candidate,root)
                self.assertEqual(opener.open.call_count,1)
    def test_rate_limited_host_stops_without_another_http_request(self):
        url='https://cdn.example.org/image.png';candidate=dict(imageUrl=url,sourceUrl='https://example.org/item',title='Device')
        opener=Mock();opener.open.side_effect=urllib.error.HTTPError(url,429,'rate limit',{},None)
        with tempfile.TemporaryDirectory() as temp,patch.object(acquisition,'public_url',side_effect=lambda s:s),patch.object(acquisition.urllib.request,'build_opener',return_value=opener):
            with self.assertRaises(urllib.error.HTTPError):acquisition.acquire(candidate,Path(temp))
            with self.assertRaisesRegex(ValueError,'rate limiting'):acquisition.acquire(candidate,Path(temp))
            self.assertEqual(opener.open.call_count,1)
    def test_shared_photo_has_one_asset_and_explicit_representative_bindings(self):
        candidate=dict(imageUrl='https://example.org/photo.jpg',sourceUrl='https://example.org/item',title='Source product')
        receipt=dict(sha256='a'*64,file='photo.jpg',downloadedUrl=candidate['imageUrl'],sourceBytesSha256='b'*64,acquiredAt='2026-12-03T00:00:00+00:00',transform='test')
        definition=dict(targets=[dict(sku=sku,name='Fictional computer',representative=True,candidates=[candidate]) for sku in ['ONE','TWO']])
        with tempfile.TemporaryDirectory() as temp,patch.object(acquisition,'acquire',return_value=receipt):
            first,rows,failed=acquisition.build(definition,Path(temp));second,_,_=acquisition.build(definition,Path(temp))
        self.assertFalse(failed);self.assertEqual(first,second);self.assertEqual(len(first['images']),1)
        image=first['images'][0];self.assertEqual(len(image['bindings']),2);self.assertEqual(image['licenseCode'],'SOURCE-REFERENCE')
        self.assertEqual(first['reviewedBy'],'AUTO_WEB_IMAGE_IMPORT');self.assertIn('Nguồn ảnh:',image['attribution'])
        self.assertNotIn('Ảnh tham khảo',image['attribution']);self.assertTrue(json.loads(image['rightsEvidence'])['representative'])
        self.assertTrue(json.loads(image['rightsEvidence'])['noIndependentRightsReview'])

if __name__=='__main__':unittest.main()
