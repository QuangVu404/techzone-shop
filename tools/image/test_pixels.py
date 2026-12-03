"""Actual image decoding/preprocessing regressions, without downloading or mocking model weights."""
import io
import struct
import unittest
import zlib
from PIL import Image,PngImagePlugin
from model_server import pixels,MediaError


def png_chunk(kind,data):return struct.pack('>I',len(data))+kind+data+struct.pack('>I',zlib.crc32(kind+data)&0xffffffff)
def oversized_header():return b'\x89PNG\r\n\x1a\n'+png_chunk(b'IHDR',struct.pack('>IIBBBBB',5001,5001,8,2,0,0,0))+png_chunk(b'IDAT',zlib.compress(b'\x00\x00\x00\x00'))+png_chunk(b'IEND',b'')


class PixelTest(unittest.TestCase):
    def failure(self,data,status,code):
        with self.assertRaises(MediaError) as failure:pixels(data)
        self.assertEqual(failure.exception.status,status);self.assertEqual(failure.exception.code,code)
    def test_empty(self):self.failure(b'',422,'EMPTY_IMAGE')
    def test_spoofed_or_corrupt(self):
        self.failure(b'<html/>',422,'INVALID_IMAGE');self.failure(b'\x89PNG\r\n\x1a\nbroken',422,'INVALID_IMAGE')
    def test_unsupported_gif(self):
        out=io.BytesIO();Image.new('RGB',(4,4),'red').save(out,'GIF');self.failure(out.getvalue(),415,'UNSUPPORTED_MEDIA')
    def test_pixel_limit_before_loading_compressed_pixels(self):self.failure(oversized_header(),413,'TOO_MANY_PIXELS')
    def test_alpha_is_white_and_metadata_is_discarded(self):
        out=io.BytesIO();image=Image.new('RGBA',(4,4),(255,0,0,0));meta=PngImagePlugin.PngInfo();meta.add_text('secret','not model input');image.save(out,'PNG',pnginfo=meta)
        actual=pixels(out.getvalue());self.assertEqual(actual.mode,'RGB');self.assertEqual(actual.getpixel((0,0)),(255,255,255));self.assertEqual(actual.info,{})
    def test_exif_orientation_is_shared_by_catalog_and_query(self):
        out=io.BytesIO();image=Image.new('RGB',(5,9),'red');exif=Image.Exif();exif[274]=6;image.save(out,'JPEG',exif=exif)
        actual=pixels(out.getvalue());self.assertEqual(actual.size,(9,5));self.assertEqual(actual.info,{})
    def test_animated_png_is_rejected(self):
        out=io.BytesIO();Image.new('RGB',(4,4),'red').save(out,'PNG',save_all=True,append_images=[Image.new('RGB',(4,4),'blue')]);self.failure(out.getvalue(),415,'UNSUPPORTED_MEDIA')


if __name__=='__main__':unittest.main()
