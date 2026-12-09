package si.srtprevajalnik.gpt;

import android.content.Context;
import java.util.*;

final class ApiUsage {
    static boolean supported(String model){
        if(model.equals("gpt-4o-2024-05-13"))return false;
        return model.matches("gpt-(?:4[.]1(?:-mini|-nano)?|4o(?:-mini)?)(?:-\\d{4}-\\d{2}-\\d{2})?");
    }
    static double cost(String model,long input,long cached,long output){
        if(!supported(model))return Double.NaN;
        double in,out,discount;
        if(model.startsWith("gpt-4.1-nano")){in=.10;out=.40;discount=.25;}
        else if(model.startsWith("gpt-4.1-mini")){in=.40;out=1.60;discount=.25;}
        else if(model.startsWith("gpt-4.1")){in=2;out=8;discount=.25;}
        else if(model.startsWith("gpt-4o-mini")){in=.15;out=.60;discount=.5;}
        else{in=2.50;out=10;discount=.5;}
        cached=Math.max(0,Math.min(input,cached));return ((input-cached+cached*discount)*in+output*out)/1e6;
    }
    static synchronized void record(Context c,String model,long input,long cached,long output){
        var p=c.getSharedPreferences("subtitle-token-usage",0);double cost=cost(model,input,cached,output);
        p.edit().putLong("input",p.getLong("input",0)+input).putLong("output",p.getLong("output",0)+output)
            .putLong("nanoUsd",p.getLong("nanoUsd",0)+(Double.isFinite(cost)?Math.round(cost*1e9):0)).apply();
    }
}
