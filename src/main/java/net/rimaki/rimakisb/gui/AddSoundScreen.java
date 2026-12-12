package net.rimaki.rimakisb.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.rimaki.rimakisb.config.ConfigManager;
import net.rimaki.rimakisb.downloader.DownloadTask;
import net.rimaki.rimakisb.downloader.DownloaderManager;
import net.rimaki.rimakisb.downloader.YtDlpResolver;
import net.rimaki.rimakisb.downloader.SourceRegistry;
import net.rimaki.rimakisb.downloader.AudioPreviewer;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.rimaki.rimakisb.gui.components.SearchBar;
import net.rimaki.rimakisb.gui.components.VoiceStatusIndicator;
import net.rimaki.rimakisb.sound.SoundEntry;
import net.rimaki.rimakisb.sound.SoundRegistry;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Browse-first library view that switches to a dedicated link/download state on URL input. */
public final class AddSoundScreen extends Screen {
    private enum State { BROWSE, LINK, DOWNLOADING, SUCCESS, ERROR }
    private static final int PANEL=0xF21E1E1E,CARD=0xFF2D2D2D,HOVER=0xFF3A3A3A,BLUE=0xFF4A9EFF,TEXT=0xFFE0E0E0,MUTED=0xFF9A9A9A;
    private static final int BORDER=0xFF333333,BORDER_STRONG=0xFF3F3F3F,INPUT=0xFF252525,DISABLED=0xFF777777,DANGER=0xFFF87171,GREEN=0xFF4ADE80,ON_ACCENT=0xFF0B1220;
    private static final int BASE_H=238,BTN_H=20;
    private static final int SECONDARY=0,PRIMARY=1,DANGER_BTN=2,DISABLED_BTN=3;
    private static final Pattern URL=Pattern.compile("(?i)^https?://[^\\s]+$");
    private final Screen parent;
    private State state=State.BROWSE;
    private DownloadTask activeTask;
    private String tab="Featured",query="",url="",saveAs="",format="OGG";
    private SearchBar search;
    private EditBox name,trimStart,trimEnd;
    private String trimStartText="",trimEndText="",sourceChoice="Auto-detect";
    private final VoiceStatusIndicator voiceStatus = new VoiceStatusIndicator();
    private volatile Preview preview;
    private volatile long metadataRequestGeneration;
    private AudioPreviewer.Request audioPreviewRequest;
    private boolean audioPreviewLoading,audioPreviewPlaying;
    private String previewButtonText="Preview";
    private volatile long playbackGeneration;
    private int px,py,pw,ph;
    private int listScroll;
    private boolean normalize;
    private String error="Could not download this audio.";
    private String browseSource="YouTube";
    private volatile List<RemoteResult> remoteResults=List.of();
    private volatile boolean remoteSearching;
    private volatile String remoteSearchError;
    private int remoteSearchGeneration;
    private boolean sourceUnavailable;
    private boolean sourceOpen, formatOpen, browseOpen;
    // Verified hosted RimakiSB provider catalog cache (loaded once per provider, then filtered locally).
    private String providerCatalogId;
    private List<RemoteResult> providerCatalog;
    private static final HttpClient PROVIDER_HTTP=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NORMAL).build();
    private static final String[] CATALOG_PATHS={"/rimakisb/sounds.json","/rimakisb/catalog.json","/rimakisb/sounds"};
    // Same convention as the main screen: forced effective 3x scale, panel expands into spare GUI space.
    private float uiScale = 1f, offX, offY;
    private int availW = 480, availH = 270;
    private void layoutScale() {
        int guiScale = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
        float forced = 3f / guiScale;
        uiScale = Math.max(0.5f, Math.min(forced, Math.min(width / 480f, height / 270f)));
        availW = Math.max(480, Math.round(width / uiScale));
        availH = Math.max(270, Math.round(height / uiScale));
        offX = (width - availW * uiScale) / 2f;
        offY = (height - availH * uiScale) / 2f;
    }
    private double designX(double x) { return (x - offX) / uiScale; }
    private double designY(double y) { return (y - offY) / uiScale; }
    private MouseButtonEvent designEvent(MouseButtonEvent e) { return new MouseButtonEvent(designX(e.x()), designY(e.y()), e.buttonInfo()); }
    private int browseCols() { return Math.max(2, Math.min(5, (pw - 24 + 8) / 228)); }

    public AddSoundScreen(Screen parent){super(Component.literal("Browse Sounds"));this.parent=parent;this.normalize=ConfigManager.get().normalizeLoudness;}
    @Override protected void init(){
        layoutScale();
        ph=Math.max(BASE_H,availH-32);
        pw=Math.max(440,availW-40);px=20;py=16;
        if(state==State.BROWSE){
            search=new SearchBar(px+12,py+32,pw-24,20, this::searchChanged);search.setHint(Component.literal("Search sounds, songs or paste a link..."));search.setValue(query);addRenderableWidget(search);
        } else if(state==State.LINK){
            name=new EditBox(font,cx()+6,nameY(),nameW()-12,20,Component.literal("Name"));name.setBordered(false);name.setTextColor(TEXT);name.setHint(Component.literal("Sound name"));name.setValue(saveAs);name.setResponder(v->saveAs=v);addRenderableWidget(name);
            trimStart=new EditBox(font,cx()+6,trimY(),66,20,Component.literal("Trim start"));trimStart.setBordered(false);trimStart.setTextColor(TEXT);trimStart.setHint(Component.literal("00:00"));trimStart.setValue(trimStartText);trimStart.setResponder(v->trimStartText=v);addRenderableWidget(trimStart);
            trimEnd=new EditBox(font,cx()+92,trimY(),66,20,Component.literal("Trim end"));trimEnd.setBordered(false);trimEnd.setTextColor(TEXT);trimEnd.setHint(Component.literal("End"));trimEnd.setValue(trimEndText);trimEnd.setResponder(v->trimEndText=v);addRenderableWidget(trimEnd);
        }
    }
    private int cx(){return px+12;}
    private int cw(){return pw-24;}
    private int footerY(){return py+ph-28;}
    private int urlY(){return py+52;}
    private int nameY(){return py+90;}
    private int trimY(){return py+128;}
    private int statusY(){return py+156;}
    private int sourceX(){return cx()+cw()-160;}
    private int nameW(){return cw()-168;}
    private int formatW(){return 96;}
    private int formatX(){return cx()+cw()-formatW();}
    private int previewW(){return 58;}
    private int urlW(){return cw()-previewW()-6;}
    private int queueLabelY(){return py+168;}
    private int queueRowTop(){return py+182;}
    private void searchChanged(String value){query=value;listScroll=0;String t=value.trim();if(URL.matcher(t).matches()&&isLinkCandidate(t)){cancelAudioPreview();url=t;saveAs="";preview=null;metadataRequestGeneration++;if(isDrmService(t)){sourceUnavailable=true;error="This service can't be downloaded.";state=State.ERROR;}else{sourceUnavailable=false;state=State.LINK;resolvePreview(t,metadataRequestGeneration);}Minecraft.getInstance().setScreenAndShow(this);return;}searchRemote(t);}
    private boolean isLinkCandidate(String value){try{java.net.URI u=java.net.URI.create(value);String h=u.getHost()==null?"":u.getHost().toLowerCase(Locale.ROOT),p=u.getPath()==null?"":u.getPath();if(h.isBlank()||p.length()<2)return false;if(isDrmService(value))return true;if(domainIs(h,"youtube.com"))return p.equals("/watch")||p.startsWith("/shorts/")||p.startsWith("/live/");if(domainIs(h,"youtu.be")||domainIs(h,"soundcloud.com")||domainIs(h,"bandcamp.com")||domainIs(h,"vimeo.com"))return p.length()>1;return sourceName(value).equals("Unsupported source")?p.toLowerCase(Locale.ROOT).matches(".*\\.(ogg|wav|mp3|m4a|aac)$"):true;}catch(Exception ignored){return false;}}
    private static boolean isDrmService(String value){try{String h=java.net.URI.create(value).getHost();return h!=null&&(h.equalsIgnoreCase("spotify.com")||h.toLowerCase(Locale.ROOT).endsWith(".spotify.com"));}catch(Exception e){return false;}}
    private void resolvePreview(String link,long request){
        CompletableFuture.supplyAsync(()->{
            java.nio.file.Path output=null;
            try {
                net.rimaki.rimakisb.downloader.YtDlpResolver.ensureBinaries().get(2,TimeUnit.MINUTES);
                output=java.nio.file.Files.createTempFile("rimakisb-metadata-",".json");
                ProcessBuilder pb=new ProcessBuilder(net.rimaki.rimakisb.downloader.YtDlpResolver.resolveYtDlpPath(),"--dump-single-json","--skip-download","--no-playlist","--no-warnings","--",link);
                pb.redirectError(ProcessBuilder.Redirect.DISCARD);pb.redirectOutput(output.toFile());Process process=pb.start();
                if(!process.waitFor(45,TimeUnit.SECONDS)){process.destroyForcibly();process.waitFor(1,TimeUnit.SECONDS);java.nio.file.Files.deleteIfExists(output);return new Preview(null,null,0,"Metadata request timed out.");}
                String json=java.nio.file.Files.readString(output,java.nio.charset.StandardCharsets.UTF_8);java.nio.file.Files.deleteIfExists(output);output=null;
                if(process.exitValue()!=0)return new Preview(null,null,0,"Source metadata is unavailable.");
                var data=com.google.gson.JsonParser.parseString(json).getAsJsonObject();
                String title=data.has("title")&&!data.get("title").isJsonNull()?data.get("title").getAsString():null;
                String uploader=data.has("uploader")&&!data.get("uploader").isJsonNull()?data.get("uploader").getAsString():null;
                double duration=data.has("duration")&&!data.get("duration").isJsonNull()?data.get("duration").getAsDouble():0;
                return new Preview(title,uploader,duration,null);
            } catch(Exception e){if(output!=null)try{java.nio.file.Files.deleteIfExists(output);}catch(Exception ignored){}return new Preview(null,null,0,"Metadata is unavailable for this source.");}
        }).thenAccept(result->{if(request==metadataRequestGeneration&&state==State.LINK&&link.equals(url))preview=result;});
    }
    private record Preview(String title,String uploader,double duration,String error){}
    private record RemoteResult(String title,String uploader,double duration,String url,String thumbnail){}
    private void searchRemote(String text){
        int generation=++remoteSearchGeneration;remoteSearchError=null;remoteResults=List.of();
        if(tab.equals("Favorites")){remoteSearching=false;return;}
        SourceRegistry.SourceInfo provider=hostedProviderByName(browseSource);
        if(provider!=null){
            // Hosted RimakiSB provider: list its whole catalog immediately (no query needed), then filter locally as the user types.
            if(provider.id.equals(providerCatalogId)&&providerCatalog!=null){remoteResults=filterProviderSounds(providerCatalog,text);remoteSearching=false;return;}
            remoteSearching=true;
            CompletableFuture.supplyAsync(()->fetchProviderSounds(provider.providerUrl),net.rimaki.rimakisb.util.ThreadUtil.downloaderExec())
                .whenComplete((results,failure)->Minecraft.getInstance().execute(()->{
                    if(generation!=remoteSearchGeneration||state!=State.BROWSE)return;remoteSearching=false;
                    if(failure!=null){remoteSearchError="Couldn't load sounds from "+provider.name+".";}
                    else{providerCatalog=results;providerCatalogId=provider.id;remoteResults=filterProviderSounds(results,query.trim());}
                }));
            return;
        }
        if(text.isBlank()){remoteSearching=false;return;}
        if(!browseSource.equals("YouTube")&&!browseSource.equals("SoundCloud")){remoteSearching=false;remoteSearchError="Search is available for YouTube, SoundCloud and RimakiSB providers.";return;}
        if(!enabledBuiltin(browseSource.equals("YouTube")?"youtube":"soundcloud")){remoteSearching=false;remoteSearchError="Enable this source in Settings > Sources first.";return;}
        remoteSearching=true;
        CompletableFuture.delayedExecutor(150,TimeUnit.MILLISECONDS).execute(()->Minecraft.getInstance().execute(()->{
            if(generation==remoteSearchGeneration&&state==State.BROWSE)runRemoteSearch(text,generation);
        }));
    }
    private void runRemoteSearch(String text,int generation){
        String source=browseSource;
        String prefix=source.equals("YouTube")?"ytsearch8:":"scsearch8:";
        java.util.concurrent.CompletableFuture.supplyAsync(()->{
            java.nio.file.Path output=null;
            try{
                YtDlpResolver.ensureBinaries().get(2,TimeUnit.MINUTES);
                output=java.nio.file.Files.createTempFile("rimakisb-search-",".json");
                Process p=new ProcessBuilder(YtDlpResolver.resolveYtDlpPath(),"--dump-single-json","--flat-playlist","--skip-download","--no-warnings","--ignore-errors","--playlist-end","8","--",prefix+text)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(output.toFile()).start();
                if(!p.waitFor(45,TimeUnit.SECONDS)){p.destroyForcibly();throw new java.io.IOException("Search timed out");}
                if(p.exitValue()!=0)throw new java.io.IOException("The selected source search failed");
                var json=com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(output)).getAsJsonObject();
                var entries=json.getAsJsonArray("entries");List<RemoteResult> results=new ArrayList<>();
                if(entries!=null)for(var el:entries){if(!el.isJsonObject())continue;var o=el.getAsJsonObject();
                    String title=stringValue(o,"title"),uploader=stringValue(o,"uploader"),link=stringValue(o,"webpage_url");
                    if(link==null)link=stringValue(o,"url");String id=stringValue(o,"id");
                    if(link!=null&&!link.startsWith("http")&&id!=null&&source.equals("YouTube"))link="https://www.youtube.com/watch?v="+id;
                    if(title!=null&&link!=null&&link.startsWith("http"))results.add(new RemoteResult(title,uploader,o.has("duration")&&!o.get("duration").isJsonNull()?o.get("duration").getAsDouble():0,link,stringValue(o,"thumbnail")));
                }
                return results;
            }catch(Exception e){throw new java.util.concurrent.CompletionException(e);}finally{if(output!=null)try{java.nio.file.Files.deleteIfExists(output);}catch(Exception ignored){}}
        },net.rimaki.rimakisb.util.ThreadUtil.downloaderExec()).whenComplete((results,failure)->Minecraft.getInstance().execute(()->{
            if(generation!=remoteSearchGeneration||state!=State.BROWSE)return;remoteSearching=false;
            if(failure!=null)remoteSearchError="Search failed. Check yt-dlp and your connection.";else remoteResults=results;
        }));
    }
    private static String stringValue(com.google.gson.JsonObject o,String key){return o.has(key)&&!o.get(key).isJsonNull()?o.get(key).getAsString():null;}
    private List<SoundEntry> entries(){
        List<SoundEntry> all=new ArrayList<>(SoundRegistry.getAllSounds());
        if(tab.equals("Favorites"))all.removeIf(s->!ConfigManager.get().getOrCreateSoundSettings(s.id).favorite);
        if(tab.equals("Sounds"))all.removeIf(s->s.duration>=30);
        if(tab.equals("Songs"))all.removeIf(s->s.duration>0&&s.duration<30);
        if(!query.isBlank())all.removeIf(s->!s.name.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT))
            &&(s.metadata==null||((s.metadata.title==null||!s.metadata.title.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT)))
            &&(s.metadata.platform==null||!s.metadata.platform.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT))))));
        all.sort((a,b)->Long.compare(b.lastModified,a.lastModified));
        if(tab.equals("Featured")&&all.size()>6)return new ArrayList<>(all.subList(0,6));
        return all;
    }
    private void drawButton(GuiGraphicsExtractor g,int x,int y,int w,int h,String label,int mx,int my,boolean primary){boolean over=hit(mx,my,x,y,w,h);g.fill(x,y,x+w,y+h,primary?(over?0xFF6BB0FF:BLUE):(over?HOVER:CARD));g.outline(x,y,w,h,primary?BLUE:0xFF333333);g.centeredText(font,label,x+w/2,y+(h-font.lineHeight)/2,primary?0xFF242424:TEXT);}
    /** Figma design-system button: 24px high in the mockup, scaled to MC's 20px rows. */
    private void panelButton(GuiGraphicsExtractor g,int x,int y,int w,int h,String label,int mx,int my,int style){
        boolean over=hit(mx,my,x,y,w,h);
        int fill,border,color;
        switch(style){
            case PRIMARY->{fill=over?0xFF6BB0FF:BLUE;border=0xFF6BB0FF;color=ON_ACCENT;}
            case DANGER_BTN->{fill=over?HOVER:CARD;border=BORDER_STRONG;color=DANGER;}
            case DISABLED_BTN->{fill=INPUT;border=BORDER;color=DISABLED;}
            default->{fill=over?HOVER:CARD;border=BORDER_STRONG;color=TEXT;}
        }
        g.fill(x,y,x+w,y+h,fill);g.outline(x,y,w,h,border);g.centeredText(font,label,x+w/2,y+(h-font.lineHeight)/2,color);
    }
    private void heading(GuiGraphicsExtractor g,String text,int x,int y){
        g.pose().pushMatrix();g.pose().translate(x,y);g.pose().scale(1.25f,1.25f);g.text(font,text,0,0,TEXT);g.pose().popMatrix();
    }
    private void field(GuiGraphicsExtractor g,int x,int y,int w,int h,int border){
        g.fill(x,y,x+w,y+h,INPUT);g.outline(x,y,w,h,border);
    }
    private void toggle(GuiGraphicsExtractor g,int x,int y,boolean on){
        g.fill(x,y,x+28,y+14,on?BLUE:INPUT);g.outline(x,y,28,14,on?0xFF6BB0FF:BORDER_STRONG);
        int knobX=on?x+16:x+2;g.fill(knobX,y+2,knobX+10,y+12,on?TEXT:MUTED);
    }
    /** Backgrounds for the Add Sound form, drawn before the input widgets so they sit on top. */
    private void drawFormChrome(GuiGraphicsExtractor g){
        int urlBorder=state==State.ERROR?DANGER:BORDER_STRONG;
        field(g,cx(),urlY(),urlW(),20,urlBorder);
        field(g,cx(),nameY(),nameW(),20,name!=null&&name.isFocused()?BLUE:BORDER_STRONG);
        g.fill(sourceX(),nameY(),sourceX()+160,nameY()+20,CARD);g.outline(sourceX(),nameY(),160,20,BORDER_STRONG);
        field(g,cx(),trimY(),78,20,trimStart!=null&&trimStart.isFocused()?BLUE:BORDER_STRONG);
        field(g,cx()+86,trimY(),78,20,trimEnd!=null&&trimEnd.isFocused()?BLUE:BORDER_STRONG);
        g.fill(formatX(),trimY(),formatX()+formatW(),trimY()+20,CARD);g.outline(formatX(),trimY(),formatW(),20,BORDER_STRONG);
        toggle(g,cx()+172,trimY()+3,normalize);
        int labelRoom=Math.max(0,formatX()-8-(cx()+208));
        String normalizeLabel=font.width("Normalize loudness")<=labelRoom?"Normalize loudness":"Normalize";
        g.text(font,font.plainSubstrByWidth(normalizeLabel,labelRoom),cx()+208,trimY()+6,TEXT);
        if(state==State.DOWNLOADING){g.fill(cx(),py+168,cx()+cw(),py+176,INPUT);g.outline(cx(),py+168,cw(),8,BORDER);}
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float pt){
        layoutScale();mx=(int)designX(mx);my=(int)designY(my);
        g.fill(0,0,width,height,0x99000000);
        g.pose().pushMatrix();g.pose().translate(offX,offY);g.pose().scale(uiScale,uiScale);
        g.fill(px,py,px+pw,py+ph,PANEL);g.outline(px,py,pw,ph,BORDER);
        if(state!=State.BROWSE)drawFormChrome(g);
        super.extractRenderState(g,mx,my,pt);
        if(state==State.BROWSE){
            g.text(font,"Browse Sounds",cx(),py+10,TEXT);voiceStatus.render(g,px+pw-112,py+8,mx,my);drawButton(g,px+pw-30,py+8,18,18,"⚙",mx,my,false);
            drawBrowse(g,mx,my);
        } else {
            heading(g,"Add Sound",cx(),py+12);
            panelButton(g,px+pw-57,py+10,45,20,"Back",mx,my,SECONDARY);
            switch(state){case LINK->drawLink(g,mx,my);case DOWNLOADING->drawDownloading(g,mx,my);case SUCCESS->drawSuccess(g,mx,my);case ERROR->drawError(g,mx,my);default->{}}
        }
        g.pose().popMatrix();
        ToastManager.render(g,font,width,height);
    }
    private void drawFormLabels(GuiGraphicsExtractor g){
        g.text(font,"URL",cx(),py+42,MUTED);
        g.text(font,"Name",cx(),py+80,MUTED);g.text(font,"Source",sourceX(),py+80,MUTED);
        g.text(font,"Trim start",cx(),py+118,MUTED);g.text(font,"Trim end",cx()+86,py+118,MUTED);
        g.text(font,"Format",formatX(),py+118,MUTED);
    }
    private void drawFormValues(GuiGraphicsExtractor g){
        String link=url==null?"":url;
        g.text(font,font.plainSubstrByWidth(link,urlW()-12),cx()+6,urlY()+6,sourceName(url).equals("Unsupported source")?DANGER:TEXT);
        if(state!=State.LINK){
            String nameText=saveAs==null?"":saveAs;
            g.text(font,font.plainSubstrByWidth(nameText,nameW()-12),cx()+6,nameY()+6,nameText.isBlank()?MUTED:TEXT);
            g.text(font,font.plainSubstrByWidth(trimStartText,66),cx()+6,trimY()+6,trimStartText.isBlank()?MUTED:TEXT);
            g.text(font,font.plainSubstrByWidth(trimEndText,66),cx()+92,trimY()+6,trimEndText.isBlank()?MUTED:TEXT);
        }
        g.text(font,font.plainSubstrByWidth(sourceChoice,138),sourceX()+8,nameY()+6,TEXT);
        g.text(font,"▾",sourceX()+146,nameY()+6,MUTED);
        g.text(font,format,formatX()+8,trimY()+6,TEXT);
        g.text(font,"▾",formatX()+formatW()-12,trimY()+6,MUTED);
    }
    private String metadataLine(){
        Preview data=preview;String line;
        if(sourceName(url).equals("Unsupported source"))line="This source is not supported.";
        else if(sourceUnavailable)line="This service can't be downloaded.";
        else if(data==null)line="Paste a link from YouTube, SoundCloud or any site yt-dlp supports.";
        else if(data.error()!=null)line=data.error();
        else{
            line=data.title()!=null?data.title():url;
            if(data.uploader()!=null)line+=" · "+data.uploader();
            if(data.duration()>0)line+=" · "+net.rimaki.rimakisb.sound.SourceMetadata.formatDuration(data.duration());
        }
        if(AudioPreviewer.hasCachedPreview(url))line+="  ·  preview cached";
        return line;
    }
    private void drawFooterCopyright(GuiGraphicsExtractor g,int rightEdge){
        int room=Math.max(0,rightEdge-12-cx());
        g.text(font,font.plainSubstrByWidth("Respect copyright and platform terms.",room),cx(),footerY()+6,MUTED);
    }
    private void drawChip(GuiGraphicsExtractor g,int x,int y,String label,int color){
        int w=Math.min(cw(),font.width(label)+22);
        g.fill(x,y,x+w,y+20,INPUT);g.outline(x,y,w,20,color);
        g.fill(x+8,y+8,x+12,y+12,color);
        g.text(font,font.plainSubstrByWidth(label,w-20),x+16,y+6,color);
    }
    private List<String> sourceOptions(){
        List<String> options=new ArrayList<>();options.add("Auto-detect");
        if(enabledBuiltin("youtube"))options.add("YouTube");
        if(enabledBuiltin("soundcloud"))options.add("SoundCloud");
        if(enabledBuiltin("bandcamp"))options.add("Bandcamp");
        if(enabledBuiltin("vimeo"))options.add("Vimeo");
        if(enabledBuiltin("direct"))options.add("Direct audio URL");
        return options;
    }
    private int popupY(int by,int items){int h=items*20+2;int y=by+22;if(y+h>py+ph-4)y=by-h-2;return Math.max(py+2,y);}
    private void drawPopup(GuiGraphicsExtractor g,int x,int by,int w,List<String> options,String selected,int mx,int my){
        int y=popupY(by,options.size()),h=options.size()*20+2;
        g.fill(x,y,x+w,y+h,0xFF1E1E1E);g.outline(x,y,w,h,BORDER_STRONG);
        for(int i=0;i<options.size();i++){int iy=y+1+i*20;boolean hov=hit(mx,my,x+1,iy,w-2,20),sel=options.get(i).equals(selected);
            if(hov)g.fill(x+1,iy,x+w-1,iy+20,HOVER);
            g.text(font,font.plainSubstrByWidth(options.get(i),w-20),x+8,iy+6,sel?BLUE:TEXT);}
    }
    private int popupIndex(int mx,int my,int x,int by,int w,int count){
        int y=popupY(by,count),i=(my-(y+1))/20;
        if(i<0||i>=count)return -1;
        return hit(mx,my,x+1,y+1+i*20,w-2,20)?i:-1;
    }
    private List<String> browsePlatforms(){
        List<String> platforms=new ArrayList<>();
        if(enabledBuiltin("youtube"))platforms.add("YouTube");
        if(enabledBuiltin("soundcloud"))platforms.add("SoundCloud");
        for(SourceRegistry.SourceInfo s:SourceRegistry.getAllSources())
            if(!s.builtIn&&s.enabled&&s.providerUrl!=null&&!s.providerUrl.isBlank()&&!platforms.contains(s.name))platforms.add(s.name);
        if(platforms.isEmpty())platforms.add("YouTube");
        return platforms;
    }
    private SourceRegistry.SourceInfo hostedProviderByName(String label){
        if(label==null)return null;
        for(SourceRegistry.SourceInfo s:SourceRegistry.getAllSources())
            if(!s.builtIn&&s.enabled&&s.providerUrl!=null&&!s.providerUrl.isBlank()&&s.name.equals(label))return s;
        return null;
    }
    private List<RemoteResult> filterProviderSounds(List<RemoteResult> all,String text){
        if(text==null||text.isBlank())return all;
        String needle=text.trim().toLowerCase(Locale.ROOT);
        List<RemoteResult> filtered=new ArrayList<>();
        for(RemoteResult r:all)if(r.title().toLowerCase(Locale.ROOT).contains(needle)||(r.uploader()!=null&&r.uploader().toLowerCase(Locale.ROOT).contains(needle)))filtered.add(r);
        return filtered;
    }
    /** Fetches a hosted RimakiSB provider's full sound catalog. Throws when no catalog endpoint answers. */
    private static List<RemoteResult> fetchProviderSounds(String baseUrl){
        for(String path:CATALOG_PATHS){
            try{
                HttpRequest request=HttpRequest.newBuilder(URI.create(baseUrl+path)).timeout(Duration.ofSeconds(6)).header("Accept","application/json").header("User-Agent","RimakiSB/1.0 (provider catalog)").GET().build();
                HttpResponse<String> response=PROVIDER_HTTP.send(request,HttpResponse.BodyHandlers.ofString());
                if(response.statusCode()==200){
                    List<RemoteResult> sounds=parseProviderSounds(response.body(),baseUrl);
                    if(sounds!=null)return sounds;
                }
            }catch(Exception ignored){}
        }
        throw new IllegalStateException("Provider catalog not found at "+baseUrl);
    }
    /** Parses a provider catalog ({"sounds":[...]} or a bare array; relative urls resolve against the provider base). */
    private static List<RemoteResult> parseProviderSounds(String body,String baseUrl){
        try{
            JsonElement root=JsonParser.parseString(body);
            JsonArray array=null;
            if(root.isJsonArray())array=root.getAsJsonArray();
            else if(root.isJsonObject()){
                JsonObject obj=root.getAsJsonObject();
                if(obj.has("sounds")&&obj.get("sounds").isJsonArray())array=obj.getAsJsonArray("sounds");
                else if(obj.has("results")&&obj.get("results").isJsonArray())array=obj.getAsJsonArray("results");
            }
            if(array==null)return null;
            List<RemoteResult> sounds=new ArrayList<>();
            for(JsonElement el:array){
                if(!el.isJsonObject())continue;
                JsonObject o=el.getAsJsonObject();
                String title=jsonString(o,"title","name");
                String soundUrl=jsonString(o,"url","direct","link","file","download");
                if(title.isBlank()||soundUrl.isBlank())continue;
                try{
                    URI resolved=new URI(baseUrl).resolve(soundUrl.trim());
                    String scheme=resolved.getScheme();
                    if(!resolved.isAbsolute()||resolved.getHost()==null||scheme==null||!(scheme.equalsIgnoreCase("http")||scheme.equalsIgnoreCase("https")))continue;
                    soundUrl=resolved.toString();
                }catch(Exception ignored){continue;}
                String uploader=jsonString(o,"uploader","author","artist","channel");
                String thumb=jsonString(o,"thumbnail","thumb","image");
                sounds.add(new RemoteResult(title,uploader,jsonDuration(o),soundUrl,thumb.isBlank()?null:thumb));
            }
            return sounds;
        }catch(Exception e){return null;}
    }
    private static String jsonString(JsonObject o,String... keys){
        for(String key:keys)if(o.has(key)&&o.get(key).isJsonPrimitive()&&o.getAsJsonPrimitive(key).isString()){String v=o.getAsJsonPrimitive(key).getAsString().trim();if(!v.isBlank())return v;}
        return "";
    }
    private static double jsonDuration(JsonObject o){
        if(!o.has("duration"))return 0;
        try{
            JsonElement v=o.get("duration");
            if(v.isJsonPrimitive()&&v.getAsJsonPrimitive().isNumber())return v.getAsDouble();
            if(v.isJsonPrimitive()&&v.getAsJsonPrimitive().isString()){
                String s=v.getAsString().trim();
                try{return Double.parseDouble(s);}catch(NumberFormatException ignored){}
                double total=0;for(String part:s.split(":"))total=total*60+Double.parseDouble(part);return total;
            }
        }catch(Exception ignored){}
        return 0;
    }
    private int queueRowLimit(){
        int limit=0;for(int i=1;queueRowTop()+(i-1)*26+24<=footerY()-2;i++)limit=i;
        return limit;
    }
    private void drawBrowse(GuiGraphicsExtractor g,int mx,int my){
        String[] tabs={"Featured","Sounds","Songs","Favorites"};int x=px+12;
        for(String t:tabs){int w= t.equals("Featured")?54: t.equals("Favorites")?62:48;drawButton(g,x,py+58,w,18,t,mx,my,t.equals(tab));x+=w+6;}
        drawButton(g,px+pw-114,py+58,102,18,font.plainSubstrByWidth(browseSource+"  ▾",96),mx,my,false);
        List<SoundEntry> list=entries();g.enableScissor(px+8,py+83,px+pw-8,py+ph-12);
        boolean providerMode=hostedProviderByName(browseSource)!=null;
        boolean onlineSearch=!tab.equals("Favorites")&&(providerMode||!query.isBlank());
        if(onlineSearch&&remoteSearching){
            // Figma "Searching Status" component: label + indeterminate blue bar (moving segment), above skeleton rows.
            int bw=220,bx=px+(pw-bw)/2,by=py+88;
            g.centeredText(font,providerMode&&query.isBlank()?"Loading "+browseSource+" sounds...":"Searching "+browseSource+"...",px+pw/2,by,TEXT);
            int barY=by+12,segW=bw*3/10;
            g.fill(bx,barY,bx+bw,barY+8,INPUT);g.outline(bx,barY,bw,8,BORDER);
            double phase=(System.currentTimeMillis()%1800)/1800.0,tri=phase<0.5?phase*2:2-phase*2;
            int fx=bx+(int)(tri*(bw-segW));g.fill(fx,barY,fx+segW,barY+8,BLUE);
            for(int i=0;i<4;i++){int yy=py+124+i*30-listScroll;g.fill(px+12,yy,px+pw-12,yy+24,0xFF292929);g.fill(px+20,yy+6,px+pw-90,yy+10,0xFF363636);g.fill(px+20,yy+15,px+pw-142,yy+19,0xFF323232);}
        }else if(onlineSearch&&remoteSearchError!=null){
            g.centeredText(font,remoteSearchError,px+pw/2,py+ph/2-4,0xFFFBBF24);
        }else if(onlineSearch&&!remoteResults.isEmpty()){
            for(int i=0;i<remoteResults.size();i++){int yy=py+86+i*34-listScroll;RemoteResult r=remoteResults.get(i);boolean over=hit(mx,my,px+12,yy,pw-24,30);g.fill(px+12,yy,px+pw-12,yy+30,over?HOVER:CARD);g.fill(px+18,yy+5,px+38,yy+25,0xFF242424);g.fill(px+25,yy+10,px+28,yy+20,BLUE);g.fill(px+25,yy+10,px+34,yy+15,BLUE);g.text(font,font.plainSubstrByWidth(r.title(),pw-112),px+44,yy+4,TEXT);String detail=(r.uploader()==null?browseSource:r.uploader())+(r.duration()>0?" · "+net.rimaki.rimakisb.sound.SourceMetadata.formatDuration(r.duration()):"");g.text(font,font.plainSubstrByWidth(detail,pw-112),px+44,yy+17,MUTED);drawButton(g,px+pw-54,yy+5,34,20,"Add",mx,my,true);}
        }else if(onlineSearch){
            if(providerMode&&query.isBlank()){
                g.centeredText(font,"No sounds yet",px+pw/2,py+ph/2-6,TEXT);
                g.centeredText(font,"This RimakiSB provider hasn't listed any sounds.",px+pw/2,py+ph/2+10,MUTED);
            }else{
                g.centeredText(font,"No results found",px+pw/2,py+ph/2-6,TEXT);
                g.centeredText(font,"Try another search or source.",px+pw/2,py+ph/2+10,MUTED);
            }
        }else if(list.isEmpty()){
            String title=SoundRegistry.getAllSounds().isEmpty()?"No sounds in your library yet":(tab.equals("Favorites")?"No favorite sounds yet":"No sounds found");
            g.centeredText(font,title,px+pw/2,py+ph/2-6,TEXT);g.centeredText(font,"Add local audio or paste a supported link above.",px+pw/2,py+ph/2+10,MUTED);
        } else {
            int cols=browseCols(),cardW=(pw-24-(cols-1)*8)/cols;
            for(int i=0;i<list.size();i++){
                int col=i%cols,row=i/cols,x0=px+12+col*(cardW+8),y0=py+86+row*34-listScroll;
                SoundEntry e=list.get(i);boolean over=hit(mx,my,x0,y0,cardW,28);g.fill(x0,y0,x0+cardW,y0+28,over?HOVER:CARD);
                g.text(font,font.plainSubstrByWidth(e.name,cardW-63),x0+24,y0+5,TEXT);g.text(font,font.plainSubstrByWidth((e.metadata!=null&&e.metadata.platform!=null?e.metadata.platform:"Local")+" · "+net.rimaki.rimakisb.sound.SourceMetadata.formatDuration(e.duration),cardW-63),x0+24,y0+17,MUTED);
                g.text(font,"♫",x0+8,y0+9,BLUE);g.fill(x0+cardW-27,y0+4,x0+cardW-9,y0+22,BLUE);g.centeredText(font,"▶",x0+cardW-18,y0+8,0xFF242424);
            }
        }
        g.disableScissor();
        if(browseOpen)drawPopup(g,px+pw-114,py+58,102,browsePlatforms(),browseSource,mx,my);
    }
    private void drawLink(GuiGraphicsExtractor g,int mx,int my){
        drawFormLabels(g);drawFormValues(g);
        panelButton(g,cx()+urlW()+6,urlY(),previewW(),20,audioPreviewLoading?"Loading…":audioPreviewPlaying?"Stop":"Preview",mx,my,SECONDARY);
        String line=metadataLine();int lineRoom=cw();
        if(font.width(line)>lineRoom)line=font.plainSubstrByWidth(line,Math.max(0,lineRoom-font.width("…")))+"…";
        boolean bad=sourceName(url).equals("Unsupported source")||sourceUnavailable||(preview!=null&&preview.error()!=null);
        g.text(font,line,cx(),statusY(),bad?DANGER:MUTED);
        drawQueue(g,mx,my);
        drawFooterCopyright(g,px+pw-145);
        panelButton(g,px+pw-145,footerY(),55,BTN_H,"Cancel",mx,my,SECONDARY);
        panelButton(g,px+pw-82,footerY(),70,BTN_H,"Download",mx,my,PRIMARY);
        if(sourceOpen)drawPopup(g,sourceX(),nameY(),160,sourceOptions(),sourceChoice,mx,my);
        if(formatOpen)drawPopup(g,formatX(),trimY(),formatW(),List.of("OGG","WAV","MP3"),format,mx,my);
    }
    private void drawDownloading(GuiGraphicsExtractor g,int mx,int my){
        drawFormLabels(g);drawFormValues(g);
        DownloadTask task=activeTask!=null?activeTask:DownloaderManager.getCurrentTask();
        double p=task==null?-1:task.progress;boolean queued=task!=null&&DownloaderManager.getCurrentTask()!=task;
        String status;
        if(task==null)status="Preparing download…";
        else if(queued)status="Queued · "+queuePosition(task)+(queuePosition(task)==1?" download ahead":" downloads ahead");
        else if(p>=0)status="Downloading "+Math.round(p*100)+"%";
        else status=task.status;
        g.text(font,font.plainSubstrByWidth(status,cw()),cx(),statusY(),TEXT);
        if(!queued&&p>=0)g.fill(cx(),py+168,cx()+(int)(cw()*Math.min(1,p)),py+176,BLUE);
        drawFooterCopyright(g,px+pw-145);
        panelButton(g,px+pw-145,footerY(),55,BTN_H,"Cancel",mx,my,DANGER_BTN);
        panelButton(g,px+pw-82,footerY(),70,BTN_H,"Download",mx,my,DISABLED_BTN);
    }
    private List<DownloadTask> queueRows(){
        List<DownloadTask> rows=new ArrayList<>();
        DownloadTask running=DownloaderManager.getCurrentTask();
        if(running!=null&&!"Complete".equals(running.status)&&!"Failed".equals(running.status)&&!"Cancelled".equals(running.status))rows.add(running);
        rows.addAll(DownloaderManager.getQueue());
        return rows;
    }
    private int queuePosition(DownloadTask task){
        int ahead=(DownloaderManager.getCurrentTask()!=null?1:0)+DownloaderManager.getQueue().indexOf(task);
        return Math.max(1,ahead);
    }
    private void drawQueue(GuiGraphicsExtractor g,int mx,int my){
        if(state!=State.LINK)return;
        int x=cx(),w=cw(),y=queueLabelY();
        List<DownloadTask> rows=queueRows();
        if(rows.isEmpty())return;
        int shown=Math.min(queueRowLimit(),rows.size());DownloadTask running=DownloaderManager.getCurrentTask();
        if(shown==0){
            int waiting=0;for(DownloadTask t:rows)if(t!=running)waiting++;
            g.text(font,(running!=null?"1 running":"0 running")+(waiting>0?" · "+waiting+" waiting":""),x,y+14,MUTED);
            return;
        }
        for(int i=0;i<shown;i++){
            DownloadTask t=rows.get(i);int yy=queueRowTop()+i*26;boolean active=t==running;
            g.fill(x,yy,x+w,yy+24,CARD);
            g.text(font,font.plainSubstrByWidth(DownloaderManager.label(t),w-32),x+6,yy+3,TEXT);
            String detail=active?(t.progress>=0?Math.round(t.progress*100)+"% · "+t.status:t.status):"Queued";
            g.text(font,font.plainSubstrByWidth(detail,w-32),x+6,yy+12,MUTED);
            if(active&&t.progress>=0){g.fill(x+6,yy+22,x+w-28,yy+24,BORDER);g.fill(x+6,yy+22,x+6+(int)((w-34)*Math.min(1,t.progress)),yy+24,BLUE);}
            panelButton(g,x+w-22,yy+4,16,16,"×",mx,my,SECONDARY);
        }
        if(rows.size()>shown)g.text(font,"+"+(rows.size()-shown)+" more",x,queueRowTop()+shown*26,MUTED);
    }
    private DownloadTask queueRowAt(int mx,int my){
        if(state!=State.LINK)return null;
        int x=cx(),w=cw();
        List<DownloadTask> rows=queueRows();
        int shown=Math.min(queueRowLimit(),rows.size());
        for(int i=0;i<shown;i++){int yy=queueRowTop()+i*26;if(hit(mx,my,x+w-22,yy+4,16,16))return rows.get(i);}
        return null;
    }
    private String completedName(){
        DownloadTask task=activeTask!=null?activeTask:DownloaderManager.getCurrentTask();
        if(task!=null&&task.outputFile!=null)return stripExtension(task.outputFile.getFileName().toString());
        return saveAs.isBlank()?host(url):saveAs;
    }
    private void drawSuccess(GuiGraphicsExtractor g,int mx,int my){
        drawFormLabels(g);drawFormValues(g);
        String name=completedName().isBlank()?"sound":completedName(),label="Downloaded \""+name+"\"";
        int maxW=Math.min(cw(),300);
        if(font.width(label)+22>maxW){
            String prefix="Downloaded \"";int room=Math.max(8,maxW-22-font.width(prefix)-font.width("\"")-6);
            label=prefix+font.plainSubstrByWidth(name,room)+"…\"";
        }
        drawChip(g,cx(),statusY()-4,label,GREEN);
        drawFooterCopyright(g,px+pw-158);
        panelButton(g,px+pw-158,footerY(),52,BTN_H,"Close",mx,my,SECONDARY);
        panelButton(g,px+pw-98,footerY(),86,BTN_H,"Add another",mx,my,PRIMARY);
    }
    private void drawError(GuiGraphicsExtractor g,int mx,int my){
        drawFormLabels(g);drawFormValues(g);
        String label=sourceUnavailable?"Source unavailable":"Download Failed";
        int chipW=Math.min(cw(),font.width(label)+22);
        drawChip(g,cx(),statusY()-4,label,DANGER);
        int messageX=cx()+chipW+10,rightReserve=sourceUnavailable?2:60,messageRoom=Math.max(0,cx()+cw()-rightReserve-messageX);
        String message=error==null?"":error;
        if(font.width(message)>messageRoom)message=font.plainSubstrByWidth(message,Math.max(0,messageRoom-font.width("…")))+"…";
        g.text(font,message,messageX,statusY()+2,MUTED);
        if(!sourceUnavailable)panelButton(g,cx()+cw()-54,statusY()-4,54,20,"Retry",mx,my,SECONDARY);
        drawFooterCopyright(g,px+pw-145);
        panelButton(g,px+pw-145,footerY(),55,BTN_H,"Cancel",mx,my,SECONDARY);
        panelButton(g,px+pw-82,footerY(),70,BTN_H,"Download",mx,my,PRIMARY);
    }
    private static String host(String u){try{return java.net.URI.create(u).getHost()==null?"":java.net.URI.create(u).getHost();}catch(Exception e){return "";}}
    private static String stripExtension(String name){int i=name.lastIndexOf('.');return i>0?name.substring(0,i):name;}
    private static boolean isDirect(String host){return !host.isBlank();}
    private boolean hit(double x,double y,int rx,int ry,int w,int h){return x>=rx&&y>=ry&&x<rx+w&&y<ry+h;}
    @Override public boolean mouseClicked(MouseButtonEvent e,boolean doubleClick){int mx=(int)designX(e.x()),my=(int)designY(e.y());if(e.button()==0){
        if(state==State.BROWSE&&hit(mx,my,px+pw-30,py+8,18,18)){cancelAudioPreview();Minecraft.getInstance().setScreenAndShow(new net.rimaki.rimakisb.config.ConfigScreen(this));return true;}
        if(state==State.BROWSE){
            if(browseOpen){List<String> platforms=browsePlatforms();int i=popupIndex(mx,my,px+pw-114,py+58,102,platforms.size());if(i>=0){browseSource=platforms.get(i);listScroll=0;searchRemote(query);}browseOpen=false;return true;}
            String[] tabs={"Featured","Sounds","Songs","Favorites"};int x=px+12;for(String t:tabs){int w=t.equals("Featured")?54:t.equals("Favorites")?62:48;if(hit(mx,my,x,py+58,w,18)){tab=t;listScroll=0;searchRemote(query);return true;}x+=w+6;}
            if(hit(mx,my,px+pw-114,py+58,102,18)){browseOpen=true;return true;}
            if(hit(mx,my,px+12,py+86,pw-24,ph-98)){
                if(!query.isBlank()&&!tab.equals("Favorites")&&!remoteResults.isEmpty()){
                    int row=Math.max(0,(my-(py+86)+listScroll)/34);if(row<remoteResults.size()){RemoteResult r=remoteResults.get(row);if(mx>=px+pw-58){url=r.url();saveAs=r.title();preview=new Preview(r.title(),r.uploader(),r.duration(),null);state=State.LINK;Minecraft.getInstance().setScreenAndShow(this);}else{url=r.url();saveAs="";preview=new Preview(r.title(),r.uploader(),r.duration(),null);state=State.LINK;Minecraft.getInstance().setScreenAndShow(this);}return true;}
                }else{int cols=browseCols(),cardW=(pw-24-(cols-1)*8)/cols;int col=Math.max(0,Math.min(cols-1,(mx-(px+12))/(cardW+8))),row=Math.max(0,(my-(py+86)+listScroll)/34),i=row*cols+col;List<SoundEntry> list=entries();if(i<list.size()){SoundRegistry.playSound(list.get(i).id);return true;}}
            }
        } else {
            if(hit(mx,my,px+pw-57,py+10,45,20)){backToBrowse();return true;}
            if(state==State.LINK){
                if(sourceOpen){int i=popupIndex(mx,my,sourceX(),nameY(),160,sourceOptions().size());if(i>=0)sourceChoice=sourceOptions().get(i);sourceOpen=false;return true;}
                if(formatOpen){int i=popupIndex(mx,my,formatX(),trimY(),formatW(),3);if(i>=0)format=List.of("OGG","WAV","MP3").get(i);formatOpen=false;return true;}
                DownloadTask row=queueRowAt(mx,my);if(row!=null){DownloaderManager.cancel(row);return true;}
                if(hit(mx,my,cx()+urlW()+6,urlY(),previewW(),20)){toggleAudioPreview();return true;}
                if(hit(mx,my,sourceX(),nameY(),160,20)){sourceOpen=true;formatOpen=false;return true;}
                if(hit(mx,my,cx()+172,trimY()+3,100,14)){normalize=!normalize;return true;}
                if(hit(mx,my,formatX(),trimY(),formatW(),20)){formatOpen=true;sourceOpen=false;return true;}
                if(hit(mx,my,px+pw-145,footerY(),55,BTN_H)){backToBrowse();return true;}
                if(hit(mx,my,px+pw-82,footerY(),70,BTN_H)){if("Unsupported source".equals(sourceName(url))){sourceUnavailable=true;error="RimakiSB only downloads audio provided by supported sources.";state=State.ERROR;}else{cancelAudioPreview();state=State.DOWNLOADING;if(!startDownload())state=State.ERROR;}Minecraft.getInstance().setScreenAndShow(this);return true;}
            }
            if(state==State.DOWNLOADING){
                if(hit(mx,my,px+pw-145,footerY(),55,BTN_H)){DownloaderManager.cancel(activeTask);backToBrowse();return true;}
                return true;
            }
            if(state==State.SUCCESS){
                if(hit(mx,my,px+pw-98,footerY(),86,BTN_H)){backToBrowse();return true;}
                if(hit(mx,my,px+pw-158,footerY(),52,BTN_H)){onClose();return true;}
                return true;
            }
            if(state==State.ERROR){
                if(hit(mx,my,cx()+cw()-54,statusY()-4,54,20)){retryDownload();return true;}
                if(hit(mx,my,px+pw-145,footerY(),55,BTN_H)){sourceUnavailable=false;backToBrowse();return true;}
                if(hit(mx,my,px+pw-82,footerY(),70,BTN_H)){retryDownload();return true;}
                return true;
            }
        }
    }return super.mouseClicked(designEvent(e),doubleClick);}
    private void retryDownload(){
        if(sourceUnavailable)return;
        state=State.DOWNLOADING;
        if(!startDownload()){state=State.ERROR;error="A previous download is still stopping. Please retry in a moment.";}
        Minecraft.getInstance().setScreenAndShow(this);
    }
    private String sourceName(String u){
        try {
            java.net.URI uri=java.net.URI.create(u);String scheme=uri.getScheme()==null?"":uri.getScheme().toLowerCase(Locale.ROOT);
            String h=uri.getHost()==null?"":uri.getHost().toLowerCase(Locale.ROOT);String path=uri.getPath()==null?"":uri.getPath().toLowerCase(Locale.ROOT);
            if(!("http".equals(scheme)||"https".equals(scheme))||uri.getRawUserInfo()!=null||!isPublicHost(h))return "Unsupported source";
            if(domainIs(h,"youtube.com")||domainIs(h,"youtu.be"))return enabledBuiltin("youtube")?"YouTube":"Unsupported source";
            if(domainIs(h,"soundcloud.com"))return enabledBuiltin("soundcloud")?"SoundCloud":"Unsupported source";
            if(domainIs(h,"bandcamp.com"))return enabledBuiltin("bandcamp")?"Bandcamp":"Unsupported source";
            if(domainIs(h,"vimeo.com"))return enabledBuiltin("vimeo")?"Vimeo":"Unsupported source";
            for(SourceRegistry.SourceInfo source:SourceRegistry.getEnabledSources()){
                if(!source.builtIn&&matchesHost(source.urlPattern,h))return source.name;
            }
            return isDirect(h)&&(path.endsWith(".mp3")||path.endsWith(".ogg")||path.endsWith(".wav")||path.endsWith(".m4a")||path.endsWith(".aac"))&&enabledBuiltin("direct")?"Direct audio URL":"Unsupported source";
        } catch(Exception ignored){return "Unsupported source";}
    }
    private static boolean enabledBuiltin(String id){SourceRegistry.SourceInfo source=SourceRegistry.getSource(id);return source!=null&&source.enabled;}
    private static boolean matchesHost(String pattern,String host){if(pattern==null||pattern.isBlank())return false;String p=pattern.toLowerCase(Locale.ROOT).trim();if(p.startsWith("*."))p=p.substring(2);try{if(p.contains("://")){String parsed=java.net.URI.create(p).getHost();if(parsed!=null)p=parsed.toLowerCase(Locale.ROOT);}}catch(Exception ignored){}return host.equals(p)||host.endsWith("."+p);}
    private static boolean domainIs(String host,String domain){return host.equals(domain)||host.endsWith("."+domain);}
    private static boolean isPublicHost(String host){
        if(host.isBlank()||host.equals("localhost")||host.endsWith(".localhost")||host.endsWith(".local")||host.endsWith(".internal"))return false;
        if(host.matches("\\d{1,3}(?:\\.\\d{1,3}){3}")){
            String[] p=host.split("\\.");int a=Integer.parseInt(p[0]),b=Integer.parseInt(p[1]),c=Integer.parseInt(p[2]),d=Integer.parseInt(p[3]);
            if(a>255||b>255||c>255||d>255)return false;
            return a>0&&a<224&&a!=10&&a!=127&&!(a==169&&b==254)&&!(a==172&&b>=16&&b<=31)
                &&!(a==192&&b==168)&&!(a==100&&b>=64&&b<=127)&&!(a==198&&(b==18||b==19));
        }
        String h=host.toLowerCase(Locale.ROOT);
        if(h.startsWith("[")&&h.endsWith("]"))h=h.substring(1,h.length()-1);
        if(h.contains(":"))return !h.equals("::")&&!h.equals("::1")&&!h.startsWith("fc")&&!h.startsWith("fd")&&!h.startsWith("fe80:")&&!h.startsWith("::ffff:");
        return true;
    }
    private boolean startDownload(){
        String detected=sourceName(url);
        if(detected.equals("Unsupported source")){error="Unsupported URL source.";state=State.ERROR;return false;}
        Double start=parseTime(trimStartText),end=parseTime(trimEndText);
        if((!trimStartText.isBlank()&&start==null)||(!trimEndText.isBlank()&&end==null)){error="Trim times look like 0:08, 1:30 or 90.";state=State.ERROR;return false;}
        if((start!=null&&start<0)||(end!=null&&end<0)){error="Trim times cannot be negative.";state=State.ERROR;return false;}
        if(start!=null&&end!=null&&end<=start){error="Trim end must be after trim start.";state=State.ERROR;return false;}
        String src=sourceChoice.equals("Auto-detect")?detected:sourceChoice;
        activeTask=DownloaderManager.enqueue(url,saveAs.isBlank()?null:saveAs,start,end,src.toLowerCase(Locale.ROOT),normalize,format);
        return activeTask!=null;
    }
    /** Accepts "90", "1:30" or "0:01:30.5"; blank means no trim. */
    private static Double parseTime(String text){
        if(text==null)return null;
        String value=text.trim();
        if(value.isEmpty())return null;
        try{
            if(value.indexOf(':')>=0){
                double total=0;
                for(String part:value.split(":"))total=total*60+Double.parseDouble(part.trim());
                return total;
            }
            return Double.parseDouble(value);
        }catch(NumberFormatException ignored){return null;}
    }
    private String nextSourceChoice(){
        List<String> options=new ArrayList<>();options.add("Auto-detect");
        if(enabledBuiltin("youtube"))options.add("YouTube");
        if(enabledBuiltin("soundcloud"))options.add("SoundCloud");
        if(enabledBuiltin("bandcamp"))options.add("Bandcamp");
        if(enabledBuiltin("vimeo"))options.add("Vimeo");
        if(enabledBuiltin("direct"))options.add("Direct audio URL");
        int index=options.indexOf(sourceChoice);
        return options.get((index+1)%options.size());
    }
    private void backToBrowse(){cancelAudioPreview();activeTask=null;state=State.BROWSE;query="";url="";preview=null;sourceChoice="Auto-detect";trimStartText="";trimEndText="";metadataRequestGeneration++;Minecraft.getInstance().setScreenAndShow(this);}
    private void toggleAudioPreview(){
        if(audioPreviewPlaying||audioPreviewLoading){cancelAudioPreview();previewButtonText="Preview";return;}
        if("Unsupported source".equals(sourceName(url)))return;
        AudioPreviewer.Request request=new AudioPreviewer.Request();audioPreviewRequest=request;audioPreviewLoading=true;previewButtonText="Preview";
        AudioPreviewer.fetch(url,request).thenAccept(pcm->Minecraft.getInstance().execute(()->{
            if(audioPreviewRequest!=request||state!=State.LINK)return;
            audioPreviewRequest=null;audioPreviewLoading=false;
            if(pcm==null){previewButtonText="No preview";return;}
            audioPreviewPlaying=SoundRegistry.playLocalPreview(pcm);previewButtonText=audioPreviewPlaying?"Stop preview":"Preview unavailable";
            long generation=++playbackGeneration;
            if(audioPreviewPlaying)CompletableFuture.delayedExecutor(8,TimeUnit.SECONDS).execute(()->Minecraft.getInstance().execute(()->{
                if(generation==playbackGeneration&&audioPreviewPlaying){SoundRegistry.stopLocalPreview();audioPreviewPlaying=false;previewButtonText="Preview";}
            }));
        }));
    }
    private void cancelAudioPreview(){
        playbackGeneration++;
        if(audioPreviewRequest!=null){audioPreviewRequest.cancel();audioPreviewRequest=null;}
        audioPreviewLoading=false;
        if(audioPreviewPlaying)SoundRegistry.stopLocalPreview();
        audioPreviewPlaying=false;previewButtonText="Preview";
    }
    @Override public boolean mouseScrolled(double x,double y,double horizontal,double vertical){double dx=designX(x),dy=designY(y);if(state==State.BROWSE&&hit(dx,dy,px+8,py+83,pw-16,ph-95)){int count=!query.isBlank()&&!tab.equals("Favorites")?remoteResults.size():(entries().size()+browseCols()-1)/browseCols();int max=Math.max(0,count*34-(ph-100));listScroll=Math.max(0,Math.min(max,listScroll-(int)Math.signum(vertical)*20));return true;}return super.mouseScrolled(dx,dy,horizontal,vertical);}
    @Override public void tick(){super.tick();if(state==State.DOWNLOADING){DownloadTask t=activeTask!=null?activeTask:DownloaderManager.getCurrentTask();if(t==null)return;if("Complete".equals(t.status)){activeTask=t;state=State.SUCCESS;Minecraft.getInstance().execute(()->Minecraft.getInstance().setScreenAndShow(this));}else if("Failed".equals(t.status)){error=t.error==null?"The source could not be downloaded.":t.error;state=State.ERROR;Minecraft.getInstance().execute(()->Minecraft.getInstance().setScreenAndShow(this));}else if("Cancelled".equals(t.status)){Minecraft.getInstance().execute(()->{if(state==State.DOWNLOADING)backToBrowse();});}}}
    @Override public boolean keyPressed(KeyEvent e){if(state==State.BROWSE&&e.key()==256){onClose();return true;}if(state!=State.BROWSE&&e.key()==256){if(state==State.DOWNLOADING)DownloaderManager.cancel(activeTask);backToBrowse();return true;}return super.keyPressed(e);}
    @Override public void onClose(){cancelAudioPreview();Minecraft.getInstance().setScreenAndShow(parent);}
}
