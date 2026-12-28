"""Build a keyboard ABI resource from a trusted index_dex.py pickle and aliases JSON.
Usage: generate.py index.pkl aliases.json output.json
"""
import collections,json,pickle,re,sys
from pathlib import Path
DESC=re.compile(r"\[*(?:L[^;]+;|[ZBCSIJFDV])")
PRIMITIVE=dict(zip("ZBCSIJFDV","boolean byte char short int long float double void".split()))
def split(d):
    args,result=d.split("(",1)[1].split(")",1)
    return DESC.findall(args),result
def java(t):
    if t.startswith("["): return java(t[1:])+"[]"
    if t.startswith("L"): return t[1:-1].replace("/",".")
    return PRIMITIVE[t]
def coarse(t):
    t=java(t)
    return t if t.split("[", 1)[0] in PRIMITIVE.values() or t.startswith(("java.","android.","com.mi.","kotlin.jvm.functions.")) else "*"
def shape(d,m):
    args,result=split(d)
    return str(bool(m["acc"] & 8)).lower()+":"+coarse(result)+":"+",".join(map(coarse,args))
def codes(m):
    return tuple(26 if op==27 else op & 255 for op in m["ops"])
def invokes(m):
    return [x for x in m["inv"] if re.fullmatch(r"L[^;]+;->[^()]+\([^()]*\).+", x)]
def fields(m):
    return [v for k,v in m["fld"] if k!="t"]
def owner(d):
    return d.split("->")[0]
def main(index,aliases,out):
    idx=pickle.load(open(index,"rb")); classes=idx["classes"]; methods=idx["methods"]
    defs={c+"->"+name+":"+t:a for c,v in classes.items() for name,t,a in v["fields"]}
    aliases=json.load(open(aliases,encoding="utf-8"))
    targets=aliases["targets"]; labels={d:id[2:] for id,d in targets.items() if id.startswith("c:")}
    rules={}; anchors={}
    by_shape=collections.defaultdict(list); callers=collections.defaultdict(list); readers=collections.defaultdict(list)
    type_refs=collections.defaultdict(list)
    for d,m in methods.items():
        if m["ops"]:
            by_shape[shape(d,m),codes(m)].append(d)
            for v in set(invokes(m)): callers[v].append(d)
            for v in set(fields(m)): readers[v].append(d)
            args,result=split(d)
            type_refs[result].append((d,"returnType",-1))
            for i,t in enumerate(args): type_refs[t].append((d,"parameter",i))
    def recipe(d,scope,kind,i=-1):
        m=methods[d]
        if not m["ops"]: return None
        sh,op=shape(d,m),codes(m)
        strings=set(m["strs"])
        matches=[v for v in by_shape[sh,op] if (scope is None or owner(v)==owner(d)) and strings <= set(methods[v]["strs"])]
        if matches!=[d]: return None
        key=d+"@"+(scope or "null")
        anchors[key]={"opcodes":[op & 255 for op in m["ops"]],"strings":list(dict.fromkeys(m["strs"])),"shape":sh}
        if scope: anchors[key]["scope"]=scope
        return dict(anchor=key,extract=kind,index=i)
    def ranked(seq):
        return sorted(seq,key=lambda d:(not methods[d]["strs"],len(methods[d]["ops"]),d))
    def class_rule(t):
        if java(t).startswith(("com.mi.","androidx.preference.","miuix.preference.")):
            return {"stable":t}
        for d in ranked(classes[t]["methods"]):
            if r:=recipe(d,None,"owner"): return r
        for v in classes[t]["methods"]:
            for d in ranked(callers[v]):
                if r:=recipe(d,None,"invokeOwner",invokes(methods[d]).index(v)): return r
        for name,ft,_ in classes[t]["fields"]:
            v=t+"->"+name+":"+ft
            for d in ranked(readers[v]):
                if r:=recipe(d,None,"fieldOwner",fields(methods[d]).index(v)): return r
        for d,kind,i in sorted(type_refs[t],key=lambda row:(not methods[row[0]]["strs"],len(methods[row[0]]["ops"]),row)):
            if r:=recipe(d,None,kind,i): return r
        raise ValueError("No class rule",t)
    for id, d in targets.items():
        if id.startswith("m:") and owner(d) not in labels: labels[owner(d)]=java(owner(d))
    for t,label in sorted(labels.items()):
        rules["c:"+label]=dict(class_rule(t),kind=classes[t]["acc"] & (0x0200|0x0400|0x4000))
    def ancestors(t):
        pending=[t]; seen=set()
        for x in pending:
            if x in seen or x not in classes: continue
            seen.add(x)
            pending.extend([classes[x]["sup"],*classes[x]["ifaces"]])
        return seen
    def method_rule(id,d):
        scope=labels[owner(d)]
        if r:=recipe(d,scope,"method"): return r
        requested=targets["c:"+id[2:].split("#")[0]]
        assert owner(d) in ancestors(requested),(id,d,requested)
        cands=[d]+sorted(t+"->"+d.split("->")[1] for t in ancestors(requested) if t!=owner(d))
        for ref in cands:
            for call in ranked(callers[ref]):
                # The resolved descriptor must still identify a declared method for reflection.
                if ref not in methods: continue
                if r:=recipe(call,labels.get(owner(call)),"invoke",invokes(methods[call]).index(ref)): return r
        sh=shape(d,methods[d])
        if [m for m in classes[owner(d)]["methods"] if shape(m,methods[m])==sh]==[d]:
            return dict(owner=scope,shape=sh)
        raise ValueError("No method rule",id,d)
    for id,d in targets.items():
        if id.startswith("m:"):
            rules[id]=dict(method_rule(id,d),static=bool(methods[d]["acc"] & 8))
        if id.startswith("f:"):
            for call in ranked(readers[d]):
                if r:=recipe(call,labels.get(owner(call)),"field",fields(methods[call]).index(d)):
                    rules[id]=dict(r,static=bool(defs[d] & 8))
                    break
            else: raise ValueError("No field rule",id,d)
    print("Generated",len(rules),"rules",len(anchors),"anchors")
    Path(out).write_text(json.dumps(dict(format=1,groups=aliases["groups"],rules=rules,anchors=anchors,reference=aliases["reference"]),indent=2,ensure_ascii=True,sort_keys=True)+"\n",encoding="utf-8")
if __name__=="__main__": main(*sys.argv[1:])
