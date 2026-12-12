package net.rimaki.rimakisb.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.rimaki.rimakisb.config.ConfigManager;
import net.rimaki.rimakisb.downloader.YtDlpResolver;

public final class IntroScreen extends Screen {
    private static final int PANEL=0xFF1E1E1E, CARD=0xFF2D2D2D, BORDER=0xFF3F3F3F, TEXT=0xFFE0E0E0, MUTED=0xFF9A9A9A, BLUE=0xFF4A9EFF;
    private final Screen parent;
    // Same convention as the main screen: forced effective 3x scale; dialog keeps its design size, centered in the expanded frame.
    private float uiScale = 1f, offX, offY;
    private int availW = 480, availH = 270, panelX, panelY;
    private static final int PANEL_W = 330, PANEL_H = 148;
    private void layoutScale() {
        int guiScale = Math.max(1, Minecraft.getInstance().getWindow().getGuiScale());
        float forced = 3f / guiScale;
        uiScale = Math.max(0.5f, Math.min(forced, Math.min(width / 480f, height / 270f)));
        availW = Math.max(480, Math.round(width / uiScale));
        availH = Math.max(270, Math.round(height / uiScale));
        offX = (width - availW * uiScale) / 2f;
        offY = (height - availH * uiScale) / 2f;
        panelX = Math.max(0, (availW - PANEL_W) / 2);
        panelY = Math.max(0, (availH - PANEL_H) / 2);
    }
    private double designX(double x) { return (x - offX) / uiScale; }
    private double designY(double y) { return (y - offY) / uiScale; }
    private volatile String setupStatus="Downloader setup is optional. You can configure it later in Settings.";
    private volatile boolean checking;

    public IntroScreen(Screen parent){super(Component.literal("RimakiSB Setup"));this.parent=parent;}

    @Override protected void init(){layoutScale();}

    @Override public void extractRenderState(GuiGraphicsExtractor g,int mx,int my,float pt){
        layoutScale();
        int dmx=(int)designX(mx),dmy=(int)designY(my);
        g.fill(0,0,width,height,0xB8000000);
        g.pose().pushMatrix();g.pose().translate(offX,offY);g.pose().scale(uiScale,uiScale);
        int w=PANEL_W,h=PANEL_H,x=panelX,y=panelY;
        g.fill(x,y,x+w,y+h,PANEL);g.outline(x,y,w,h,BORDER);
        g.centeredText(font,"Welcome to RimakiSB",x+w/2,y+14,TEXT);
        g.centeredText(font,"Play custom sounds from a compact soundboard.",x+w/2,y+37,MUTED);
        g.centeredText(font,"Press B to open it. Right-click a sound for options.",x+w/2,y+51,MUTED);
        g.text(font,"DOWNLOADER SETUP",x+12,y+73,BLUE);
        g.text(font,font.plainSubstrByWidth(setupStatus,w-24),x+12,y+88,MUTED);
        drawButton(g,x+12,y+116,128,22,checking?"Checking…":"Set up downloader",dmx,dmy,false);
        drawButton(g,x+w-102,y+116,90,22,"Continue",dmx,dmy,true);
        super.extractRenderState(g,dmx,dmy,pt);
        g.pose().popMatrix();
    }

    private void drawButton(GuiGraphicsExtractor g,int x,int y,int w,int h,String label,int mx,int my,boolean primary){
        boolean hover=mx>=x&&mx<x+w&&my>=y&&my<y+h;
        g.fill(x,y,x+w,y+h,primary?(hover?0xFF6BB0FF:BLUE):(hover?0xFF3A3A3A:CARD));
        g.outline(x,y,w,h,primary?BLUE:BORDER);g.centeredText(font,label,x+w/2,y+(h-font.lineHeight)/2,primary?0xFF242424:TEXT);
    }

    private void setupDownloader(){
        if(checking)return;checking=true;setupStatus="Checking yt-dlp and ffmpeg…";
        YtDlpResolver.ensureBinaries().whenComplete((unused,error)->Minecraft.getInstance().execute(()->{
            checking=false;
            boolean yt=available(YtDlpResolver.resolveYtDlpPath()),ff=available(YtDlpResolver.resolveFfmpegPath());
            setupStatus=yt&&ff?"yt-dlp and ffmpeg are ready.":"Some tools are missing. Open Settings > Executable to install or choose them.";
        }));
    }
    private static boolean available(String path){
        try{String name=java.nio.file.Path.of(path).getFileName().toString().toLowerCase(java.util.Locale.ROOT);String flag=name.equals("ffmpeg")||name.equals("ffmpeg.exe")?"-version":"--version";Process p=new ProcessBuilder(path,flag).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();if(!p.waitFor(10,java.util.concurrent.TimeUnit.SECONDS)){p.destroyForcibly();return false;}return p.exitValue()==0;}catch(Exception e){return false;}
    }

    private void finish(){
        ConfigManager.get().introCompleted=true;ConfigManager.saveImmediate();
        Minecraft.getInstance().setScreenAndShow(new net.rimaki.rimakisb.gui.SoundboardScreen(true));
    }
    @Override public boolean mouseClicked(MouseButtonEvent e,boolean doubleClick){
        if(e.button()!=0)return true;layoutScale();double ex=designX(e.x()),ey=designY(e.y());int w=PANEL_W,x=panelX,y=panelY;
        if(ex>=x+12&&ex<x+140&&ey>=y+116&&ey<y+138){setupDownloader();return true;}
        if(ex>=x+w-102&&ex<x+w-12&&ey>=y+116&&ey<y+138){finish();return true;}
        return true;
    }
    @Override public void onClose(){finish();}
}
