#include <jni.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include "quickjs.h"

typedef struct { JNIEnv *env; jobject host; jmethodID fetch; time_t until; int remaining; } State;
static time_t now(void) { struct timespec ts; clock_gettime(CLOCK_MONOTONIC, &ts); return ts.tv_sec; }
static int expired(JSRuntime *rt, void *p) { return now() >= ((State*)p)->until; }
static jbyteArray bytes(JNIEnv *e,const char *p,size_t n) {
    if(!p || n>4194304) return NULL;
    jbyteArray a=(*e)->NewByteArray(e,n);
    if(a) (*e)->SetByteArrayRegion(e,a,0,n,(const jbyte*)p);
    return a;
}
/* Copies the pending Java exception's message so scripts see why a bridge call failed
   (network error, request budget, DOM budget, ...) instead of a generic "Network failure". */
static void takeMessage(JNIEnv *e,char *out,size_t cap) {
    jthrowable ex=(*e)->ExceptionOccurred(e);
    (*e)->ExceptionClear(e);
    if(!ex) return;
    jclass ec=(*e)->GetObjectClass(e,ex);
    if(ec){
        jmethodID gm=(*e)->GetMethodID(e,ec,"getMessage","()Ljava/lang/String;");
        if((*e)->ExceptionCheck(e)) (*e)->ExceptionClear(e);
        if(gm){
            jstring js=(jstring)(*e)->CallObjectMethod(e,ex,gm);
            if((*e)->ExceptionCheck(e)) (*e)->ExceptionClear(e);
            if(js){
                const char *m=(*e)->GetStringUTFChars(e,js,NULL);
                if(m){ snprintf(out,cap,"%.199s",m); (*e)->ReleaseStringUTFChars(e,js,m); }
                (*e)->DeleteLocalRef(e,js);
            }
        }
        (*e)->DeleteLocalRef(e,ec);
    }
    (*e)->DeleteLocalRef(e,ex);
}
static JSValue fetch(JSContext *c, JSValueConst self,int argc,JSValueConst *argv) {
    State *s=JS_GetContextOpaque(c);
    if(argc!=1 || s->remaining--<=0 || expired(NULL,s)) return JS_ThrowTypeError(c,"Request limit");
    JNIEnv *e=s->env;
    size_t n=0;
    const char *str=JS_ToCStringLen(c,&n,argv[0]);
    if(!str) return JS_EXCEPTION;
    jbyteArray req=bytes(e,str,n);
    JS_FreeCString(c,str);
    if(!req) return JS_ThrowTypeError(c,"Request too large");
    jbyteArray res=(*e)->CallObjectMethod(e,s->host,s->fetch,req);
    (*e)->DeleteLocalRef(e,req);
    if((*e)->ExceptionCheck(e)){
        char msg[240]; msg[0]=0;
        takeMessage(e,msg,sizeof msg);
        return JS_ThrowTypeError(c,"%s",msg[0]?msg:"Network failure");
    }
    if(!res) return JS_ThrowTypeError(c,"Invalid reply");
    jbyte *data=(*e)->GetByteArrayElements(e,res,NULL);
    if(!data) return JS_EXCEPTION;
    JSValue v=JS_NewStringLen(c,(const char*)data,(*e)->GetArrayLength(e,res));
    (*e)->ReleaseByteArrayElements(e,res,data,JNI_ABORT);
    (*e)->DeleteLocalRef(e,res);
    return v;
}
static JSValue eval(JNIEnv *e, JSContext *c,jbyteArray a,const char *name){
    int n=(*e)->GetArrayLength(e,a);
    char *buf=js_malloc(c,n+1);
    if(!buf) return JS_EXCEPTION;
    (*e)->GetByteArrayRegion(e,a,0,n,(jbyte*)buf);
    buf[n]=0;
    JSValue v=JS_Eval(c,buf,n,name,JS_EVAL_TYPE_MODULE);
    js_free(c,buf);
    return v;
}
JNIEXPORT jbyteArray JNICALL Java_com_pico_mydouyin_spatial_ui_HppJs_run(
    JNIEnv *e,jobject host,jbyteArray code,jbyteArray runner,jboolean network,jint timeoutSec){
    int limit=network ? (timeoutSec>0 ? timeoutSec : 60) : 3;
    /* Every bridge operation (HTTP, DOM, codec) costs one token. The old 8192 budget was really an
       HTTP-count limit and broke plugins that hash in a loop for a site's proof-of-work challenge;
       HTTP requests are now bounded in HppHost (64 per call) and this is only an infinite-loop net. */
    State s={e,host,(*e)->GetMethodID(e,(*e)->GetObjectClass(e,host),"fetch","([B)[B"),now()+limit,network?2000000:256};
    if(!s.fetch) return NULL;
    JSRuntime *rt=JS_NewRuntime();
    if(!rt) return NULL;
    JS_SetMemoryLimit(rt,64*1024*1024);
    JS_SetMaxStackSize(rt,384*1024);
    JS_SetInterruptHandler(rt,expired,&s);
    JSContext *c=JS_NewContext(rt),*job=NULL;
    if(!c){JS_FreeRuntime(rt);return NULL;}
    JS_SetContextOpaque(c,&s);
    JSValue g=JS_GetGlobalObject(c);
    JS_SetPropertyStr(c,g,"__request",JS_NewCFunction(c,fetch,"request",1));
    JSValue v=JS_UNDEFINED;
    jbyteArray result=NULL;
    for(int i=0;i<2;i++){
        v=i?eval(e,c,runner,"runner.js"):eval(e,c,code,"plugin.js");
        if(JS_IsException(v)) break;
        while(JS_IsJobPending(rt) && !expired(rt,&s)){
            if(JS_ExecutePendingJob(rt,&job)<0) break;
        }
        int status=JS_PromiseState(c,v);
        JS_FreeValue(c,v);
        if(status!=JS_PROMISE_FULFILLED || expired(rt,&s)) goto done;
        if(i==1){
            v=JS_GetPropertyStr(c,g,"__out");
            if(JS_IsString(v)){
                size_t n=0;
                const char *out=JS_ToCStringLen(c,&n,v);
                result=bytes(e,out,n);
                if(out) JS_FreeCString(c,out);
            }
            JS_FreeValue(c,v);
        }
    }
done:
    if(!result){
        /* Say why nothing came back: script budget hit, or script ended without finishing. */
        const char *err=expired(rt,&s)?"{\"error\":\"timeout\"}":"{\"error\":\"failed\"}";
        result=bytes(e,err,strlen(err));
    }
    JS_FreeValue(c,g);
    JS_FreeContext(c);
    JS_FreeRuntime(rt);
    return result;
}
