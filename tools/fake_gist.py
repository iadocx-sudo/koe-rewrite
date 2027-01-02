"""試験用の偽GitHub Gist。スマホ→Gist→PC の形式を、Kotlin・C#・この見本の3つで突き合わせる。
  python3 fake_gist.py serve 8099            サーバー
  python3 fake_gist.py check TOKEN OUT_DIR   届いている分を復号して OUT_DIR に書く
  python3 fake_gist.py put TOKEN FILE        スマホの代わりに1枚置く"""
import sys,json,re,os,hashlib,hmac,base64,subprocess,time,urllib.request
B='http://127.0.0.1:%s'%os.environ.get('PORT','8099')
def keys(t): return hashlib.pbkdf2_hmac('sha1',t.encode(),b'pattoshot-link-v1',10000,64)
def aes(d,k,iv,data): return subprocess.run(['openssl','enc','-'+d,'-aes-256-cbc','-K',k.hex(),'-iv',iv.hex()],input=data,stdout=subprocess.PIPE,check=True).stdout
def seal(t,p):
    k=keys(t); iv=os.urandom(16); c=aes('e',k[:32],iv,p); return iv+c+hmac.new(k[32:],iv+c,'sha256').digest()
def open_(t,b):
    k=keys(t); assert hmac.compare_digest(hmac.new(k[32:],b[:-32],'sha256').digest(),b[-32:]),'MAC'
    return aes('d',k[:32],b[:16],b[16:-32])
def req(m,u,d=None):
    r=urllib.request.Request(u if u.startswith('http') else B+u,method=m,data=d and json.dumps(d).encode(),headers={'Authorization':'Bearer x'})
    return urllib.request.urlopen(r).read()
def serve(port):
    from http.server import ThreadingHTTPServer,BaseHTTPRequestHandler
    G={'other':{'id':'other','description':'別アプリ','files':{'memo.json':{'content':'{}'}}}}; n=[0]
    class H(BaseHTTPRequestHandler):
        protocol_version='HTTP/1.1'
        def log_message(s,f,*a): print(s.command,s.path,a[1] if len(a)>1 else '',flush=True)
        def out(s,c,b=b'',h={}):
            s.send_response(c)
            for k,v in h.items(): s.send_header(k,v)
            s.send_header('Content-Length',str(len(b))); s.end_headers(); s.wfile.write(b)
        def auth(s):
            a=s.headers.get('Authorization','')
            if a.endswith(' ') or not a or 'bad' in a: s.out(401); return False
            return True
        def do_POST(s):
            d=s.rfile.read(int(s.headers['Content-Length']))
            if not s.auth(): return
            if os.path.exists('/tmp/gist_down'): return s.out(503)
            n[0]+=1; i='%032x'%n[0]; g=json.loads(d); assert g['public'] is False; g['id']=i; G[i]=g; s.out(201,json.dumps({'id':i}).encode())
        def do_GET(s):
            m=re.match(r'/u/(\w+)/raw/\w+/(.+)$',s.path)
            if m: return s.out(200,G[m[1]]['files'][m[2]]['content'].encode())
            if not s.auth(): return
            h='http://'+s.headers['Host']
            b=json.dumps([{'id':i,'description':g['description'],'files':{f:{'filename':f,'raw_url':'%s/u/%s/raw/abc/%s'%(h,i,f),'size':len(v['content'])} for f,v in g['files'].items()}} for i,g in reversed(list(G.items()))],ensure_ascii=True).encode()
            e='W/"%s"'%hashlib.md5(b).hexdigest()
            if s.headers.get('If-None-Match')==e: return s.out(304)
            s.out(200,b,{'ETag':e})
        def do_DELETE(s):
            if not s.auth(): return
            G.pop(s.path.split('/')[-1],None); s.out(204)
    ThreadingHTTPServer(('0.0.0.0',int(port)),H).serve_forever()
def main():
    a=sys.argv
    if a[1]=='serve': serve(a[2])
    elif a[1]=='put':
        s=base64.b64encode(seal(a[2],open(a[3],'rb').read())).decode(); P=int(os.environ.get('PART','3000000')); l=[s[i:i+P] for i in range(0,len(s),P)]; t=int(time.time()*1000)
        req('POST','/gists',{'description':'t','public':False,'files':{'pshot_%d_%dof%d.txt'%(t,i+1,len(l)):{'content':x} for i,x in enumerate(l)}})
    elif a[1]=='check':
        os.makedirs(a[3],exist_ok=True); c=0
        for g in json.loads(req('GET','/gists')):
            f=sorted((int(re.search(r'_(\d+)of',k)[1]),v['raw_url'],k) for k,v in g['files'].items() if k.startswith('pshot_'))
            if not f: continue
            assert len(f)==int(re.search(r'of(\d+)',f[0][2])[1])
            b=open_(a[2],base64.b64decode(b''.join(req('GET',u) for _,u,_ in f)))
            n=os.path.join(a[3],g['id']+('.png' if b[:2]==b'\x89P' else '.jpg')); open(n,'wb').write(b); print(n,len(b)); c+=1
        print('COUNT',c)
main()
