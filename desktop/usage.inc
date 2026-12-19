    static String forecast(String model,long bytes,int files){
        long lines=Math.max(files,bytes/68);
        return usd(estimateCost(model,lines,lines*36,files+lines/30));
    }
    final String model;
    long input,output;
    double amount,estimated;
    ApiUsage(String model){ this.model=model; }
    void estimate(List<SrtDocument.Line> lines){
        estimated=estimateCost(model,lines.size(),lines.stream().mapToLong(l->l.source().length()).sum(),SrtDocument.batches(lines).size());
    }
    void record(JSONObject response){
        var u=response.optJSONObject("usage");
        if(u==null){amount=Double.NaN;return;}
        var d=u.optJSONObject("input_tokens_details");
        long a=u.optLong("input_tokens"),b=u.optLong("output_tokens");
        input+=a;output+=b;
        amount+=cost(model,a,d==null?0:d.optLong("cached_tokens"),d==null?0:d.optLong("cache_write_tokens"),b);
    }
    String summary(){return input+output==0?"": "  ·  "+(input+output)+" "+Ui.t("žetonov")+"  ·  "+usd(amount);}
}
