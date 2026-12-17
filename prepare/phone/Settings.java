/** Known Enco X3 fields. A physical device is selected by its only matching
 * bond and sole active A2DP output before any read. Unknown combinations are
 * observable but never rewritten. Recovery accepts only our two intermediates. */
final class Settings {
    final boolean sole, worn, supported;
    final int quality, effect, game, codec;
    Settings(boolean only,boolean wear,boolean valid,int hi,int mode,int gaming,int wire) {
        sole=only;worn=wear;supported=valid;quality=hi;effect=mode;game=gaming;codec=wire;
    }
    boolean known(){return sole && supported && (quality==0 || quality==1) && (effect==0 || effect==2);}
    boolean original(){return known() && effect==2 && quality==0;}
    boolean staging(){return known() && effect==0 && quality==0;}
    boolean high(){return known() && effect==0 && quality==1;}
    boolean compatible(){return known() && worn && game==0 && (codec==7 || codec==8);}
    String blocker() {
        if(!sole)return "SINGLE";
        if(!worn)return "WEAR";
        if(!supported || game<0 || !known())return "SETTINGS";
        if(game!=0)return "GAME";
        if(!original())return "BASE";
        if(!compatible())return "LHDC";
        return null;
    }
    String summary() {
        // No device address, name, packet bytes or serial.
        return "EAR "+(sole?1:0)+" "+(worn?1:0)+" "+quality+" "+effect+" "+game+" "+codec;
    }
}
