import unittest,concurrent.futures
from query_cache import QueryVectorCache
class CacheTest(unittest.TestCase):
    def test_ttl_lru_model_scope_and_disabled(self):
        now=[10.];c=QueryVectorCache(2,5,lambda:now[0]);c.put(('model1','a'),[[1,0]]);c.put(('model1','b'),[[0,1]])
        self.assertEqual(c.get(('model1','a')),((1.,0.),));c.put(('model1','c'),[[.5,.5]])
        self.assertIsNone(c.get(('model1','b')));self.assertIsNone(c.get(('model2','a')))
        now[0]=15.;self.assertIsNone(c.get(('model1','a')))
        off=QueryVectorCache(0,5);off.put('x',[[1]]);self.assertIsNone(off.get('x'))
    def test_immutable_bounded_parallel_access(self):
        c=QueryVectorCache(8,60);v=[[1,0]];c.put('original',v);v[0][0]=99
        self.assertEqual(c.get('original'),((1.,0.),))
        def work(n):c.put(n,[[n]]);c.get(n)
        with concurrent.futures.ThreadPoolExecutor(8) as e:list(e.map(work,range(100)))
        self.assertLessEqual(len(c.values),8)
    def test_policy_bounds(self):
        for capacity,ttl in [(-1,60),(1025,60),(1,0),(1,3601)]:
            with self.assertRaises(ValueError):QueryVectorCache(capacity,ttl)
if __name__=='__main__':unittest.main()
