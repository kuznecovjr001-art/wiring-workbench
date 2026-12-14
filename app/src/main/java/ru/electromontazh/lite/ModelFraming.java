package ru.electromontazh.lite;

/** Distance to fit a centered bounding box in a vertical 35 degree perspective view. */
final class ModelFraming {
    static final double TAN=Math.tan(Math.toRadians(17.5));
    private ModelFraming() {}

    static double distance(double[] half,double yaw,double pitch,double aspect,double minimum) {
        double y=Math.toRadians(yaw), p=Math.toRadians(pitch);
        double sy=Math.sin(y), cy=Math.cos(y), sp=Math.sin(p), cp=Math.cos(p);
        double d=minimum*1.08/TAN;
        // Eight corners, including the near side: a portrait screen can constrain width before height.
        for (int k=0;k<8;k++) {
            double x=(k&1)==0 ? -half[0] : half[0];
            double h=(k&2)==0 ? -half[1] : half[1];
            double z=(k&4)==0 ? -half[2] : half[2];
            double horizontal=cy*x-sy*z;
            double axial=sy*x+cy*z;
            double vertical=cp*h-sp*axial;
            double depth=cp*axial+sp*h;
            double extent=Math.max(Math.abs(horizontal)/Math.max(aspect,1e-6),Math.abs(vertical));
            d=Math.max(d,depth+1.08*extent/TAN);
        }
        return d;
    }

    static double zoom(double radius,double dist,double factor,double aspect) {
        if (!Double.isFinite(factor) || factor<=0) return dist;
        double low=Math.min(dist,radius*0.06);
        double high=Math.max(dist,radius*Math.max(7,5/Math.max(aspect,1e-6)));
        return Math.max(low,Math.min(high,dist/factor));
    }
}
