"""Windows isolation harness for the recorded local test stack. No external model."""
from pathlib import Path
import sys, os, subprocess as sp, time, socket, secrets, shutil, tempfile, json
import httpx, psycopg
root=Path.cwd()
if not __debug__ or sys.platform!='win32' or not (root/'docs/v20-final/demo_windows.py').is_file():
    raise SystemExit('Run from the project root with normal Windows Python')
if __name__=='__main__' and sys.argv[1:] not in (['java'],['chrome'],['recover']):
    raise SystemExit('Select java, chrome or recover')
(root/'.artifacts/closing').mkdir(parents=True,exist_ok=True)
out=Path(tempfile.mkdtemp(dir=root/'.artifacts/closing'))
print(out,flush=True)
bin=root/'.artifacts/pg16-vector/bin'
pg=out/'data'
handles={}
ports=[]
for _ in range(6):
    with socket.socket() as s:
        s.bind(('127.0.0.1',0))
        ports.append(s.getsockname()[1])
assert len(set(ports))==6
db,r,a,j,k,w=ports
url=lambda p:f'http://127.0.0.1:{p}'
pw=secrets.token_hex(24)
env={x:y for x,y in os.environ.items() if not x.startswith(('DEEPSEEK','V13_','V14_','V15_','V20_','SPRING_','COMPANION_','QWEN','PG','OPENAI','AGENT_','MANAGEMENT_','SERVER_','JAVA_TOOL_OPTIONS','JDK_JAVA_OPTIONS'))}
env.update(JAVA_HOME='D:/java21',POSTGRES_USER='companion',POSTGRES_PASSWORD=pw,DATABASE_URL=f'jdbc:postgresql://127.0.0.1:{db}/postgres',REDIS_HOST='127.0.0.1',REDIS_PORT=str(r),REDIS_PASSWORD=secrets.token_hex(24),AGENT_PROVIDER='mock',RAG_ENABLED='false',AGENT_TOKEN=secrets.token_hex(32),AGENT_URL=url(a),BACKEND_URL=url(j),WEB_URL=url(w),COMPANION_IT='true',BROWSER_PATH=os.environ['LOCALAPPDATA']+'/Google/Chrome/Application/chrome.exe',NO_PROXY='127.0.0.1,localhost')
def run(name,args,cwd=root,bg=False):
    with (out/(name+'.log')).open('ab') as log:
        p=sp.Popen(args,cwd=cwd,env=env,stdin=sp.DEVNULL,stdout=log,stderr=sp.STDOUT,creationflags=sp.CREATE_NO_WINDOW)
    if bg:
        handles[name]=p
        return
    try: assert p.wait(480)==0,name
    except sp.TimeoutExpired: p.kill(); raise
    print(name,'ok',flush=True)
def stop(name):
    p=handles.pop(name)
    if p.poll() is None: p.terminate(); p.wait(15)
def wait(check,n=100):
    for i in range(n):
        try:
            if check():return
        except (OSError,httpx.HTTPError):pass
        time.sleep(.5)
    raise RuntimeError(str(check))
def pgstart():
    run('pgstart',[bin/'pg_ctl.exe','-D',pg,'-l',out/'postgres.log','-o',f'-p {db} -h 127.0.0.1','-w','start'])
def pgstop():run('pgstop',[bin/'pg_ctl.exe','-D',pg,'-m','fast','-w','stop'])
def redis():
    d=Path(tempfile.mkdtemp(dir=out))
    (d/'local.conf').write_text(f"bind 127.0.0.1\nport {r}\nrequirepass {env['REDIS_PASSWORD']}\nsave \"\"\n")
    run('redis',['D:/redis/redis-server.exe','local.conf'],d,True)
    wait(lambda:socket.create_connection(('127.0.0.1',r),1).close() is None,20)
def sql(q,params=()):
    with psycopg.connect(host='127.0.0.1',dbname='postgres',port=db,user='companion',password=pw,connect_timeout=4) as c:
        cursor=c.execute(q,params)
        if cursor.description:return cursor.fetchall()
def init():
    with tempfile.NamedTemporaryFile(mode='w',dir=out,delete=False) as f:f.write(pw+'\n')
    try:run('init',[bin/'initdb.exe','-D',pg,'-U','companion','-A','scram-sha-256','--pwfile='+f.name,'--encoding=UTF8','--locale=C'])
    finally:Path(f.name).unlink()
    pgstart()
    for q in ['CREATE EXTENSION vector','CREATE SCHEMA knowledge','CREATE ROLE companion_retriever','GRANT USAGE ON SCHEMA knowledge TO companion_retriever','ALTER DEFAULT PRIVILEGES IN SCHEMA knowledge GRANT SELECT ON TABLES TO companion_retriever']:sql(q)
    redis()
def main():
    init()
    if sys.argv[1]=='java':
        run('java',[shutil.which('mvn'),'-B','-ntp','-f','backend/pom.xml','verify'])
    else: exercise()

def ready(port,path):
    return httpx.get(url(port)+path,timeout=4,trust_env=False).status_code==200
def agent():
    target=['companion_agent.main:app'] if sys.argv[1:2]==['chrome'] else ['closing_lab:app','--app-dir','../scripts']
    run('agent',[sys.executable,'-m','uvicorn',*target,'--host','127.0.0.1','--port',str(a)],root/'agent',True)
    wait(lambda:ready(a,'/health'))
    assert httpx.get(url(a)+'/internal/metrics',headers={'Authorization':'Bearer '+env['AGENT_TOKEN']},trust_env=False).json()['provider']=='MockModel'
def java(port):
    run(str(port),['D:/java21/bin/java.exe','-jar',root/'backend/target/companion-backend-0.1.0-SNAPSHOT.jar',f'--server.port={port}',f'--management.server.port={port}','--spring.config.location=classpath:/application.yml','--spring.config.additional-location=','--companion.followup.scan-delay=1s'],out,True)
    wait(lambda:ready(port,'/actuator/health/readiness'),160)
def exercise():
    java(j)
    if sys.argv[1]=='chrome':
        from psycopg import sql as pgsql
        kp=secrets.token_hex(24)
        sql(pgsql.SQL('ALTER ROLE companion_retriever LOGIN PASSWORD {}').format(pgsql.Literal(kp)))
        env.update(RAG_ENABLED='true',EMBEDDING_MODEL_PATH=str(root/'agent/.cache/embeddings/bge-small-zh-v1.5'),KNOWLEDGE_READ_DSN=f'postgresql://companion_retriever:{kp}@127.0.0.1:{db}/postgres',KNOWLEDGE_WRITE_DSN=f'postgresql://companion:{pw}@127.0.0.1:{db}/postgres')
        run('seed',[sys.executable,'-m','companion_agent.seed_knowledge'],root/'agent')
        del env['KNOWLEDGE_WRITE_DSN']
    agent()
    print('MockModel and Java ready',flush=True)
    if sys.argv[1]=='chrome':
        env['CORE_OFFLINE_E2E']='1'
        run('web',['node','node_modules/vite/bin/vite.js','preview','--strictPort','--port',str(w)],root/'web',True)
        wait(lambda:ready(w,'/'))
        run('chrome',['node','node_modules/@playwright/test/cli.js','test','--output',out/'results','--reporter=line'],root/'web')
    else: recover()


def recover():
    from datetime import datetime,timedelta,timezone
    import uuid
    sys.path.insert(0,str(root/'scripts'))
    from smoke import Client
    from v20b_api import STYLE,conversation,make_scheduled
    def account():
        c=Client(url(j))
        data=dict(username='lab'+secrets.token_hex(6),password='B3'+secrets.token_hex(14))
        q=c.request('POST','/api/auth/captcha')['question']
        c.request('POST','/api/auth/register',dict(**data,confirmPassword=data['password'],captchaAnswer=str(sum(map(int,q.split(' + '))))),status=201)
        login(c,data)
        return c,data
    def login(c,data):
        c.request('POST','/api/auth/login',data,status=204,form=True)
        return c.request('GET','/api/auth/me')['id']
    def marker(value):
        print(value,flush=True)
        with (out/'checks.txt').open('a') as f:f.write(value+'\n')
    c,user=account()
    owner=c.request('GET','/api/auth/me')['id']
    req=c.request
    p=conversation(c)
    profile=dict(name='小禾',tone='bright',support='listen')
    req('PUT','/api/companion',profile)
    card=req('POST','/api/styles',dict(name='晨光',description='合成',features=STYLE,source='description',confirmed=True),status=201)
    selected=req('PUT','/api/styles/selection',dict(styleId=card['id'],paused=False))
    mem=[req('POST','/api/memories',dict(text=t,category='interest',confirmed=True),status=201)['id'] for t in ('我喜欢画画','我喜欢下棋')]
    req('DELETE','/api/memories/'+mem[1],status=204)
    msg=dict(text='今天去书店散步了',clientMessageId=uuid.uuid4().hex)
    raw=req('POST',p+'/turns',msg,stream=True)
    assert 0<=raw.index('event:accepted')<raw.index('event:delta')<raw.index('event:done')
    settings=req('GET','/api/followup/settings')
    req('PUT','/api/followup/settings',dict(settings,quietStart=None,quietEnd=None,enabled=True,zoneId='Asia/Shanghai'))
    job,_=make_scheduled(c,p,datetime.now(timezone(timedelta(hours=8)))+timedelta(days=1))
    history=req('GET',p+'/messages')
    def restored():
        assert req('GET','/api/auth/me')['id']==owner
        assert req('GET','/api/companion')==profile
        library=req('GET','/api/styles')
        assert library['selection']==selected and library['cards'][0]['features']==card['features']
        assert [m['id'] for m in req('GET','/api/memories')]==mem[:1]
        assert req('GET',p+'/messages')==history
        row=req('GET','/api/agreements')[0]
        assert row['id']==job and row['status']=='pending'
    restored()
    marker('PASS profile style selection memory save/delete history pending SSE event order')
    d,deleted=account()
    second=Client(url(j))
    login(second,deleted)
    d.request('POST','/api/auth/delete-account',dict(password=deleted['password'],confirmation='注销账号'),status=204)
    second.request('GET','/api/auth/me',status=401)
    stop(str(j))
    assert ready(a,'/health')
    java(j)
    restored()
    second.request('GET','/api/auth/me',status=401)
    assert req('POST',p+'/turns',msg,stream=True,status=409)['code']=='duplicate_turn'
    marker('PASS Java restart agent alive revoked session denied duplicate rejected')
    stop('agent')
    restored()
    failed=req('POST',p+'/turns',dict(text='断开模拟',clientMessageId=uuid.uuid4().hex),stream=True)
    assert 'event:error' in failed and 'event:done' not in failed
    agent()
    raw=req('POST',p+'/turns',dict(text='恢复模拟',clientMessageId=uuid.uuid4().hex),stream=True)
    assert 'event:done' in raw
    history=req('GET',p+'/messages')
    marker('PASS agent down Java reads available error then new SSE done')
    pgstop()
    assert httpx.get(url(j)+'/actuator/health/readiness',timeout=15,trust_env=False).status_code==503
    marker('PASS readiness returned 503 during DB outage')
    pgstart()
    wait(lambda:ready(j,'/actuator/health/readiness'))
    restored()
    marker('PASS PostgreSQL restart readiness and connection pool recovered')
    stop('redis')
    redis()
    wait(lambda:ready(j,'/actuator/health/readiness'))
    req('GET','/api/auth/me',status=401)
    login(c,user)
    restored()
    marker('PASS empty Redis old session denied re-login restored')
    for name in (str(j),'agent','redis'):stop(name)
    pgstop()
    pgstart()
    redis()
    agent()
    java(j)
    java(k)
    login(c,user)
    restored()
    second.request('GET','/api/auth/me',status=401)
    assert sql('select count(*) from app_user where username=%s',(deleted['username'],))==[(0,)]
    marker('PASS full stack cold restart pending preserved and deleted user absent')
    sql("update companion_agreement set planned_at=now()-interval '1 second',next_attempt_at=now() where id=%s and status='pending'",(job,))
    def delivered():
        return sql("select status,attempts from companion_agreement where id=%s",(job,))==[('completed',1)]
    wait(delivered,45)
    def once():
        assert delivered()
        assert sql('select count(*) from followup_execution e join chat_message m on m.id=e.message_id where e.agreement_id=%s',(job,))==[(1,)]
        assert sql('select count(*) from chat_message where turn_id=%s',(job,))==[(1,)]
        assert len(req('GET',p+'/messages'))==len(history)+1
    time.sleep(4)
    once()
    marker('PASS two schedulers attempts=1 executions=1 linked messages=1')
    stop(str(j))
    stop(str(k))
    java(j)
    java(k)
    time.sleep(3)
    once()
    marker('PASS both schedulers restarted still one delivery')

if __name__=='__main__':
    try:main()
    finally:
        for h in reversed(list(handles)):stop(h)
        if (pg/'postmaster.pid').exists():pgstop()
