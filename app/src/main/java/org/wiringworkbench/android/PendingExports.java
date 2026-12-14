package org.wiringworkbench.android;

import android.os.Bundle;

/** The system document picker may return after the screen or the activity has changed. */
final class PendingExports {
    static final class Target {
        final long cabinet, job;
        final byte[] printDigest;
        Target(long cabinet,long job,byte[] printDigest) {
            this.cabinet=cabinet;
            this.job=job;
            this.printDigest=printDigest;
        }
    }

    private Bundle requests=new Bundle();

    void start(int request,long cabinet,long job) { start(request,cabinet,job,null); }
    void start(int request,long cabinet,long job,byte[] printDigest) {
        requests.putLongArray(Integer.toString(request),new long[]{cabinet,job});
        requests.putByteArray("stamp"+request,printDigest);
    }
    Target take(int request) {
        String key=Integer.toString(request);
        long[] pair=requests.getLongArray(key);
        requests.remove(key);
        byte[] digest=requests.getByteArray("stamp"+request);
        requests.remove("stamp"+request);
        return pair==null || pair.length!=2?null:new Target(pair[0],pair[1],digest);
    }
    void save(Bundle state) { state.putBundle("documentExports",new Bundle(requests)); }
    void restore(Bundle state) {
        Bundle saved=state.getBundle("documentExports");
        if(saved!=null) requests=new Bundle(saved);
    }
}
