"""Replay a generated ABI resource on a trusted index and simulate default-package renaming.
Usage: verify.py index.pkl resource.json aliases.json
"""
import collections,json,pickle,re,sys
from pathlib import Path
from generate import coarse, codes, fields, invokes, java, owner, shape, split
def validate(index,reference,aliases,rename=False):
    idx=pickle.load(open(index,"rb"))
    c=idx["classes"]; m=idx["methods"]
    ref=json.loads(Path(reference).read_text(encoding="utf-8")); targets=json.loads(Path(aliases).read_text(encoding="utf-8"))["targets"]
    # Change every default-package name, including parameter types and references.
    # The persisted witnesses remain untouched, as they would on an APK update.
    if rename:
        def renamed(value):
            return re.sub(r"L[^;(): ]+;", lambda t: t[0] if "/" in t[0] else "Lrenamed_" + t[0][1:], value)
        c={renamed(t):{**v,"sup":renamed(v["sup"] or ""),"ifaces":list(map(renamed,v["ifaces"])),
            "methods":list(map(renamed,v["methods"])),"fields":[(n,renamed(t),a) for n,t,a in v["fields"]]} for t,v in c.items()}
        m={renamed(d):{**v,"inv":list(map(renamed,v["inv"])),
            "fld":[(k,renamed(f)) for k,f in v["fld"]]} for d,v in m.items()}
        targets={k:renamed(d) for k,d in targets.items()}
    done={}; cache={}
    pool=collections.defaultdict(list)
    for d,data in m.items():
        pool[(shape(d,data),codes(data))].append(d)
    def symbol(k):
        if k in done:return done[k]
        rule=ref["rules"][k]
        if "stable" in rule: found=rule["stable"]
        elif "owner" in rule:
            host=symbol("c:"+rule["owner"])
            found,=[d for d in c[host]["methods"] if shape(d,m[d])==rule["shape"]]
        else:
            a=rule["anchor"]
            if a not in cache:
                w=ref["anchors"][a]; sc=symbol("c:"+w["scope"]) if "scope" in w else None
                cache[a],=[d for d in pool[w["shape"],tuple(26 if o==27 else o for o in w["opcodes"])]
                    if (sc is None or owner(d)==sc) and set(w["strings"]).issubset(m[d]["strs"])]
            d=cache[a]; i=rule["index"]; ex=rule["extract"]
            if ex=="method":found=d
            elif ex=="owner":found=owner(d)
            elif ex.startswith("invoke"):
                found=invokes(m[d])[i]
                if ex.endswith("Owner"):found=owner(found)
            elif ex.startswith("field"):
                found=fields(m[d])[i]
                if ex.endswith("Owner"):found=owner(found)
            elif ex=="parameter":found=split(d)[0][i]
            elif ex=="returnType":found=split(d)[1]
        assert k not in targets or found == targets[k], (k,found,targets[k])
        done[k]=found
        return found
    def compatible(group,r,t):
        id="c:"+java(r)
        if id in group: return symbol(id)==t
        return r == t if coarse(r) != "*" else t.startswith(("L", "["))
    def ancestors(t):
        seen=set();todo=[t]
        for x in todo:
            if x not in c or x in seen:continue
            seen.add(x);todo+=c[x]["ifaces"]+[c[x]["sup"]]
        return seen
    for group,ids in ref["groups"].items():
        for k in ids:
            d=symbol(k); r=ref["reference"][k]; rule=ref["rules"][k]
            if k.startswith("c:"):
                assert rule["kind"]==c[d]["acc"] & (0x200|0x400|0x4000),(k,d)
                continue
            t="c:"+k[2:].split("#")[0]
            assert owner(d) in ancestors(symbol(t)),(k,d,t)
            if k.startswith("m:"):
                a,b=split(d); ra,rb=split(r)
                assert len(a)==len(ra) and compatible(ids,rb,b) and all(compatible(ids,x,y) for x,y in zip(ra,a)),(k,d,r)
                assert rule["static"]==bool(m[d]["acc"]&8),(k,d)
            else:
                name,t=d.split("->")[1].split(":")
                acc,=[flag for n,ft,flag in c[owner(d)]["fields"] if (n,ft)==(name,t)]
                assert compatible(ids,r.rsplit(":",1)[1],t) and rule["static"]==bool(acc&8),(k,d)
        print(group,len(ids))
    print("PASS:",len(done),"profile rules,",len(cache),"unique witnesses")
if __name__=="__main__":
    if not __debug__:
        raise RuntimeError("Run with assertions enabled")
    validate(*sys.argv[1:])
    validate(*sys.argv[1:], rename=True)
