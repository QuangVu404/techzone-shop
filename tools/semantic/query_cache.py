"""Bounded in-memory query-vector cache. No catalog/business/audio/image data or persistence."""
import threading,time
from collections import OrderedDict
class QueryVectorCache:
    def __init__(self,capacity=128,ttl_seconds=60,clock=time.monotonic):
        if not 0<=capacity<=1024 or not 0<ttl_seconds<=3600:raise ValueError('Invalid bounded query-cache policy')
        self.capacity=capacity;self.ttl=ttl_seconds;self.clock=clock;self.values=OrderedDict();self.lock=threading.Lock()
    def get(self,key):
        if not self.capacity:return None
        with self.lock:
            entry=self.values.get(key)
            if entry is None:return None
            if entry[0]<=self.clock():del self.values[key];return None
            self.values.move_to_end(key);return entry[1]
    def put(self,key,vectors):
        if not self.capacity:return
        # Immutable numeric vectors; callers cannot change a later response.
        value=tuple(tuple(float(n) for n in v) for v in vectors)
        with self.lock:
            now=self.clock()
            for old in [k for k,v in self.values.items() if v[0]<=now]:del self.values[old]
            self.values[key]=(now+self.ttl,value);self.values.move_to_end(key)
            while len(self.values)>self.capacity:self.values.popitem(last=False)
