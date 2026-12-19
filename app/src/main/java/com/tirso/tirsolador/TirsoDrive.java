package com.tirso.tirsolador;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import org.drinkless.tdlib.Client;
import org.drinkless.tdlib.TdApi;
import org.json.JSONObject;
import java.io.File;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/** Process-level TDLib client; UI callbacks and catalog mutations are serialized on main. */
final class TirsoDrive {
    enum Stage { CONFIG, CONNECTING, QR, PHONE, PASSWORD, CODE, READY, ERROR, OTHER }
    interface Listener { void changed(boolean catalogChanged); }
    static final class Source {
        final Console console;
        final List<TdApi.Chat> candidates=new ArrayList<>();
        long chatId;
        String title="", issue=T.t("Sin grupo asignado");
        Source(Console c){console=c;}
    }
    private static TirsoDrive instance;
    static synchronized TirsoDrive get(Context context){if(instance==null)instance=new TirsoDrive(context.getApplicationContext());return instance;}
    private final Context context;
    private final SharedPreferences prefs;
    private final SecretStore secrets;
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile Client client;
    private Listener listener;
    private final Map<Long,TdApi.Chat> chats=new HashMap<>();
    final EnumMap<Console,Source> sources=new EnumMap<>(Console.class);
    /** Game files counted in each channel by the last full scan (chat id -> files). */
    final Map<Long,Integer> fileCounts=new HashMap<>();
    private final Map<Integer,TdApi.File> files=new HashMap<>();
    private final Set<Integer> requestedDownloads=new HashSet<>();
    private final Set<Integer> watchedFiles=new HashSet<>();
    Stage stage=Stage.CONFIG;
    String status=T.t("Conecta tu biblioteca de Telegram"), qrLink="", error="";
    boolean discovering,syncing;
    long accountId;
    private int generation;
    private int clientGeneration;
    private boolean starting,logoutRequested,restartRequested,parametersSent,qrRequested,pendingQr;
    private final Runnable authTimeout=()->{if(stage==Stage.CONNECTING){qrRequested=false;stage=Stage.ERROR;error=T.t("Telegram tardó demasiado en responder. Comprueba la conexión y vuelve a intentar.");publish(false);}};
    private void watchAuth(){main.removeCallbacks(authTimeout);main.postDelayed(authTimeout,45000);}
    private int lastDownloadPercent=-1;
    private final java.util.LinkedHashSet<Console> refreshQueue=new java.util.LinkedHashSet<>();
    private final Set<Integer> deletingFiles=new HashSet<>();
    private final Map<Integer,Game> playAfterDelete=new HashMap<>();
    private TirsoDrive(Context context){
        this.context=context;prefs=context.getSharedPreferences("tirsodrive",Context.MODE_PRIVATE);secrets=new SecretStore(context);
        for(Console c:Console.coreConsoles())sources.put(c,new Source(c));
    }
    void attach(Listener listener){this.listener=listener;}
    void detach(Listener listener){if(this.listener==listener)this.listener=null;}
    private void publish(boolean catalog){if(listener!=null)listener.changed(catalog);}
    boolean skipped(){return prefs.getBoolean("offlineSkipped",false);}
    void skip(){prefs.edit().putBoolean("offlineSkipped",true).apply();}
    void enterConnection(){prefs.edit().putBoolean("offlineSkipped",false).apply();start();}
    boolean onboarded(){return prefs.getBoolean("onboarded",false);}
    void finishOnboarding(){if(stage==Stage.READY)prefs.edit().putBoolean("onboarded",true).putBoolean("offlineSkipped",false).apply();}
    static boolean validHash(String hash){return hash!=null&&hash.matches("[a-fA-F0-9]{32}");}
    private String hash() throws Exception {
        String local=secrets.get("apiHash");return local.isEmpty()?BuildConfig.TELEGRAM_API_HASH.trim():local;
    }
    void showConfig(){stage=Stage.CONFIG;error="";publish(false);}
    void configureHash(String hash){
        if(!validHash(hash)){error=T.t("El API hash debe tener 32 caracteres hexadecimales.");publish(false);return;}
        try{
            secrets.put("apiHash",hash);error="";
            if(client!=null){restartRequested=true;generation++;syncing=false;discovering=false;checked(new TdApi.Close());}
            else start();
        }catch(Exception e){error=T.t("No se pudo guardar la configuración protegida del dispositivo.");publish(false);}
    }
    void start(){
        if(client!=null){retry();return;}if(starting)return;
        try{if(!validHash(hash())){stage=Stage.CONFIG;status=T.t("Configura TirsoDrive para generar el QR");error=T.t("Falta el API hash de TirsoDrive en esta instalación.");publish(false);return;}}
        catch(Exception e){stage=Stage.ERROR;error=T.t("No se pudo abrir la configuración cifrada. Revisa las credenciales en Ajustes.");publish(false);return;}
        starting=true;parametersSent=false;qrRequested=false;stage=Stage.CONNECTING;status=T.t("Conectando con Telegram…");watchAuth();publish(false);
        new Thread(()->{
            try{
                System.loadLibrary("tdjni");
                Client.execute(new TdApi.SetLogStream(new TdApi.LogStreamEmpty()));
                Client.execute(new TdApi.SetLogVerbosityLevel(0));
                main.post(()->{
                    try{
                        int session=++clientGeneration;
                        client=Client.create(object->main.post(()->{if(session==clientGeneration)update(object);}),
                            e->main.post(()->{if(session==clientGeneration)nativeError();}),
                            e->main.post(()->{if(session==clientGeneration)nativeError();}));
                        starting=false;retry();
                    }catch(Throwable e){starting=false;stage=Stage.ERROR;error=T.t("No se pudo crear la sesión nativa de Telegram.");publish(false);}
                });
            }catch(Throwable e){main.post(()->{starting=false;stage=Stage.ERROR;error=T.t("No se pudo iniciar TDLib en este dispositivo.");publish(false);});}
        },"tdlib-start").start();
    }
    private void nativeError(){error=T.t("Telegram encontró un problema de conexión. Puedes reintentar.");publish(false);}
    private void send(TdApi.Function<?> function,Consumer<TdApi.Object> result){
        Client current=client;if(current==null)return;
        current.send(function,object->main.post(()->{if(current==client)result.accept(object);}));
    }
    private void checked(TdApi.Function<?> function){send(function,object->{if(object instanceof TdApi.Error)fail((TdApi.Error)object);});}
    private void fail(TdApi.Error failure){
        if(failure.message.contains("API_ID_INVALID")||failure.message.contains("API_HASH_INVALID"))error=T.t("Telegram rechazó las credenciales de la aplicación. Revisa el API hash de TirsoDrive.");
        else if(failure.message.contains("PASSWORD_HASH_INVALID"))error=T.t("La contraseña de verificación adicional no es correcta.");
        else if(failure.message.contains("PHONE_CODE_INVALID"))error=T.t("El código no es correcto. Comprueba el último código recibido.");
        else if(failure.message.startsWith("FLOOD_WAIT"))error=T.t("Telegram solicita esperar antes de reintentar.");
        else if(failure.message.contains("PHONE_NUMBER_INVALID"))error=T.t("Telegram no reconoce ese número. Escríbelo con el código de país, por ejemplo +1 809 555 0123.");
        else if(failure.message.contains("PHONE_NUMBER_BANNED"))error=T.t("Telegram ha bloqueado ese número.");
        else if(failure.message.contains("PHONE_NUMBER_FLOOD")||failure.message.contains("PHONE_PASSWORD_FLOOD"))error=T.t("Demasiados intentos con ese número. Espera unas horas o usa el código QR.");
        else if(failure.message.contains("UPDATE_APP_TO_LOGIN"))error=T.t("Telegram no permite iniciar sesión con número en esta app. Usa el código QR desde Telegram en otro teléfono, tablet o la TV.");
        else error=T.t("No se pudo completar la solicitud a Telegram (código ")+failure.code+"): "+failure.message;
        // Phone app: back to the "phone number / QR" choice so you can try again.
        if(phoneAttempt){phoneAttempt=false;stage=Stage.PHONE;status=T.t("Inicia sesión con tu número de Telegram");}
        publish(false);
    }
    void retry(){if(client==null){start();return;}error="";if(stage==Stage.ERROR){qrRequested=false;parametersSent=false;}send(new TdApi.GetAuthorizationState(),this::authorization);}
    private void update(TdApi.Object object){
        if(object instanceof TdApi.UpdateAuthorizationState)authorization(((TdApi.UpdateAuthorizationState)object).authorizationState);
        else if(object instanceof TdApi.UpdateNewChat){TdApi.Chat c=((TdApi.UpdateNewChat)object).chat;chats.put(c.id,c);}
        else if(object instanceof TdApi.UpdateChatTitle){TdApi.UpdateChatTitle u=(TdApi.UpdateChatTitle)object;TdApi.Chat c=chats.get(u.chatId);if(c!=null)c.title=u.title;}
        else if(object instanceof TdApi.UpdateFile)fileUpdated(((TdApi.UpdateFile)object).file);
        else if(object instanceof TdApi.UpdateNewMessage){TdApi.Message nm=((TdApi.UpdateNewMessage)object).message;syncMessage(nm);presenceMessage(nm);socialMessage(nm);friendsChanged();}
        else if(object instanceof TdApi.UpdateMessageContent){
            TdApi.UpdateMessageContent u=(TdApi.UpdateMessageContent)object;
            if(u.chatId==friendsChat()&&u.chatId!=0)send(new TdApi.GetMessage(u.chatId,u.messageId),r->{if(r instanceof TdApi.Message){presenceMessage((TdApi.Message)r);socialMessage((TdApi.Message)r);friendsChanged();}});
        }
        else if(object instanceof TdApi.UpdateDeleteMessages){
            TdApi.UpdateDeleteMessages u=(TdApi.UpdateDeleteMessages)object;
            if(u.isPermanent&&u.chatId==friendsChat()&&u.chatId!=0){socialDeleted(u.messageIds);friendsChanged();}
        }
        else if(object instanceof TdApi.UpdateMessageSendSucceeded){
            TdApi.UpdateMessageSendSucceeded u=(TdApi.UpdateMessageSendSucceeded)object;
            if(u.oldMessageId==presenceTemp&&presenceTemp!=0){presenceTemp=0;myPresenceMsg=u.message.id;}
            for(Assist a:assists.values()){if(a.msgId==u.oldMessageId)a.msgId=u.message.id;if(a.takeMsg==u.oldMessageId)a.takeMsg=u.message.id;if(a.doneMsg==u.oldMessageId)a.doneMsg=u.message.id;}
            Rec rc=recs.remove(u.oldMessageId);if(rc!=null){rc.msgId=u.message.id;recs.put(rc.msgId,rc);}
            SharedCol sc=sharedCols.remove(u.oldMessageId);if(sc!=null){sc.msgId=u.message.id;sharedCols.put(sc.msgId,sc);}
            Done<Long> d=pendingUploads.remove(u.oldMessageId);if(d!=null)d.done(u.message.id,null);
        }else if(object instanceof TdApi.UpdateMessageSendFailed){
            TdApi.UpdateMessageSendFailed u=(TdApi.UpdateMessageSendFailed)object;if(u.oldMessageId==presenceTemp)presenceTemp=0;Done<Long> d=pendingUploads.remove(u.oldMessageId);if(d!=null)d.done(0L,errorText(u.error));
        }
    }
    private void authorization(TdApi.Object object){
        if(object instanceof TdApi.Error){fail((TdApi.Error)object);return;}
        error="";
        if(object instanceof TdApi.AuthorizationStateWaitTdlibParameters){
            if(parametersSent)return;parametersSent=true;
            stage=Stage.CONNECTING;status=T.t("Preparando tu sesión protegida…");
            try{
                TdApi.SetTdlibParameters p=new TdApi.SetTdlibParameters();
                p.useTestDc=false;p.databaseDirectory=new File(context.getFilesDir(),"telegram/database").getAbsolutePath();
                p.filesDirectory=new File(context.getFilesDir(),"telegram/files").getAbsolutePath();p.databaseEncryptionKey=secrets.databaseKey();
                p.useFileDatabase=true;p.useChatInfoDatabase=true;p.useMessageDatabase=true;p.useSecretChats=false;
                p.apiId=BuildConfig.TELEGRAM_API_ID;p.apiHash=hash();p.systemLanguageCode="es";p.deviceModel=android.os.Build.MODEL;
                p.systemVersion=android.os.Build.VERSION.RELEASE;p.applicationVersion=BuildConfig.VERSION_NAME;send(p,r->{if(r instanceof TdApi.Error){parametersSent=false;stage=Stage.ERROR;fail((TdApi.Error)r);}});
            }catch(Exception e){stage=Stage.ERROR;error=T.t("No se pudo preparar el almacenamiento seguro de Telegram.");}
        }else if(object instanceof TdApi.AuthorizationStateWaitPhoneNumber&&pendingPhone!=null){
            // The number was typed while the QR was showing: Telegram had to start over first, now it is sent.
            String n=pendingPhone;pendingPhone=null;pendingQr=false;phoneAttempt=true;stage=Stage.CONNECTING;status=T.t("Enviando el código…");watchAuth();
            sendPhone(n);
        }else if(object instanceof TdApi.AuthorizationStateWaitPhoneNumber){
            // Phone app: you choose phone number or QR (a phone can't scan its own screen). TV: QR straight away.
            if(BuildConfig.PHONE&&!pendingQr&&!qrRequested){stage=Stage.PHONE;status=T.t("Inicia sesión con tu número de Telegram");publish(false);return;}
            if(qrRequested)return;requestQr();
        }else if(object instanceof TdApi.AuthorizationStateWaitOtherDeviceConfirmation){
            pendingQr=false;stage=Stage.QR;status=T.t("Escanea el QR desde Telegram en tu teléfono");qrLink=((TdApi.AuthorizationStateWaitOtherDeviceConfirmation)object).link;
        }else if(object instanceof TdApi.AuthorizationStateWaitPassword){stage=Stage.PASSWORD;qrLink="";status=T.t("Tu cuenta requiere la contraseña de verificación en dos pasos");
        }else if(object instanceof TdApi.AuthorizationStateWaitCode){phoneAttempt=false;stage=Stage.CODE;qrLink="";status=T.t("Telegram solicita un código de verificación");
        }else if(object instanceof TdApi.AuthorizationStateReady){
            stage=Stage.READY;qrLink="";status=T.t("Sesión conectada");
            if(accountId==0)send(new TdApi.GetMe(),me->{
                if(me instanceof TdApi.User){
                    long previous=prefs.getLong("accountId",0);accountId=((TdApi.User)me).id;
                    if(previous!=accountId){new Library(context).clearTelegram();publish(true);}
                    prefs.edit().putLong("accountId",accountId).apply();discover();if(friendsChat()!=0){loadFriends();presenceChanged();}else autoFriends();Sync.soon(6000);
                }else if(me instanceof TdApi.Error)fail((TdApi.Error)me);
            });
        }else if(object instanceof TdApi.AuthorizationStateLoggingOut){stage=Stage.CONNECTING;status=T.t("Cerrando sesión…");
        }else if(object instanceof TdApi.AuthorizationStateClosed){
            client=null;clientGeneration++;stage=Stage.CONFIG;qrLink="";accountId=0;generation++;syncing=false;discovering=false;chats.clear();
            for(Source s:sources.values()){s.chatId=0;s.title="";s.issue=T.t("Sin grupo asignado");s.candidates.clear();}files.clear();requestedDownloads.clear();watchedFiles.clear();
            if(logoutRequested||restartRequested){logoutRequested=false;restartRequested=false;start();}
            else{status=T.t("Sesión cerrada. Vuelve a conectar.");}
        }else if(object instanceof TdApi.AuthorizationStateClosing){stage=Stage.CONNECTING;status=T.t("Cerrando la conexión…");
        }else{stage=Stage.OTHER;qrLink="";status=T.t("Telegram requiere un paso adicional. Completa la verificación en su aplicación o vuelve a conectar.");}
        publish(false);
    }
    void password(String password){error="";checked(new TdApi.CheckAuthenticationPassword(password));}
    /** Signs in with a phone number: Telegram then sends a code to your Telegram app. */
    private boolean phoneAttempt;
    private String pendingPhone;
    private boolean phoneRestarted;
    void phoneNumber(String number){
        String n=number.replaceAll("[^0-9+]","");error="";pendingQr=false;phoneAttempt=true;stage=Stage.CONNECTING;status=T.t("Enviando el código…");watchAuth();publish(false);
        if(client==null){pendingPhone=n;phoneRestarted=false;start();return;}
        // Telegram only takes a number in some steps: ask which step it is in first.
        send(new TdApi.GetAuthorizationState(),st->{
            if(st instanceof TdApi.AuthorizationStateWaitPhoneNumber||st instanceof TdApi.AuthorizationStateWaitCode||st instanceof TdApi.AuthorizationStateWaitPassword){
                sendPhone(n);
            }else if(st instanceof TdApi.AuthorizationStateWaitOtherDeviceConfirmation){
                // A QR code is waiting to be scanned: Telegram has to start over, then the number is sent.
                pendingPhone=n;phoneRestarted=true;restartRequested=true;generation++;checked(new TdApi.Close());
            }else{
                // Still connecting / starting: sent as soon as Telegram asks for a number.
                pendingPhone=n;phoneRestarted=false;
            }
        });
    }
    private void sendPhone(String n){
        send(new TdApi.SetAuthenticationPhoneNumber(n,null),r->{
            if(!(r instanceof TdApi.Error))return;
            TdApi.Error e=(TdApi.Error)r;
            // Telegram wasn't ready for a number after all: start it over once and send it again.
            if(e.message!=null&&e.message.contains("unexpected")&&!phoneRestarted&&client!=null){pendingPhone=n;phoneRestarted=true;restartRequested=true;generation++;checked(new TdApi.Close());return;}
            fail(e);
        });
    }
    /** Switches to the QR code (scan it from Telegram on another phone). */
    void useQr(){
        if(stage==Stage.ERROR)qrRequested=false;
        error="";pendingQr=true;pendingPhone=null;phoneAttempt=false;stage=Stage.CONNECTING;status=T.t("Generando código QR…");watchAuth();publish(false);
        if(client==null){start();return;}
        send(new TdApi.GetAuthorizationState(),st->{
            if(st instanceof TdApi.AuthorizationStateWaitPhoneNumber){if(!qrRequested)requestQr();}
            else if(st instanceof TdApi.AuthorizationStateWaitOtherDeviceConfirmation){pendingQr=false;authorization(st);}
            else if(st instanceof TdApi.AuthorizationStateWaitCode||st instanceof TdApi.AuthorizationStateWaitPassword){restartRequested=true;checked(new TdApi.Close());}
            else if(st instanceof TdApi.Error){pendingQr=false;stage=Stage.ERROR;fail((TdApi.Error)st);}
        });
    }
    private void requestQr(){
        pendingQr=false;qrRequested=true;stage=Stage.CONNECTING;status=T.t("Generando código QR…");watchAuth();publish(false);
        send(new TdApi.RequestQrCodeAuthentication(new long[0]),r->{if(r instanceof TdApi.Error){qrRequested=false;stage=Stage.ERROR;fail((TdApi.Error)r);}});
    }
    void code(String code){error="";checked(new TdApi.CheckAuthenticationCode(code));}
    void logout(){
        stage=Stage.CONNECTING;status=T.t("Cerrando sesión…");
        generation++;syncing=false;discovering=false;logoutRequested=true;requestedDownloads.clear();watchedFiles.clear();files.clear();
        prefs.edit().remove("binding_"+accountId).putBoolean("onboarded",false).putBoolean("offlineSkipped",false).remove("accountId").apply();
        new Library(context).clearTelegram();accountId=0;chats.clear();for(Source s:sources.values()){s.chatId=0;s.candidates.clear();s.title="";}
        publish(true);checked(new TdApi.LogOut());
    }
    void discover(){
        if(stage!=Stage.READY||accountId==0||discovering||syncing)return;
        discovering=true;error="";status=T.t("Buscando grupos principales y archivados…");
        int token=++generation;publish(false);
        loadList(new TdApi.ChatListMain(),0,token,()->loadList(new TdApi.ChatListArchive(),0,token,()->assign(token)));
    }
    private void loadList(TdApi.ChatList list,int page,int token,Runnable finished){
        if(token!=generation)return;
        if(page>=1000){discovering=false;error=T.t("La lista de chats superó el límite de esta versión. No se modificaron las fuentes.");publish(false);return;}
        send(new TdApi.LoadChats(list,100),object->{
            if(token!=generation)return;
            if(object instanceof TdApi.Ok)loadList(list,page+1,token,finished);
            else if(object instanceof TdApi.Error&&((TdApi.Error)object).code==404){
                send(new TdApi.GetChats(list,10000),result->{
                    if(token!=generation)return;
                    if(result instanceof TdApi.Chats)hydrate(((TdApi.Chats)result).chatIds,0,token,finished);
                    else{discovering=false;if(result instanceof TdApi.Error)fail((TdApi.Error)result);}
                });
            }
            else{discovering=false;if(object instanceof TdApi.Error)fail((TdApi.Error)object);}
        });
    }
    private void hydrate(long[] ids,int index,int token,Runnable finished){
        if(token!=generation)return;
        while(index<ids.length&&chats.containsKey(ids[index]))index++;
        if(index>=ids.length){finished.run();return;}
        int next=index+1;
        send(new TdApi.GetChat(ids[index]),result->{
            if(token!=generation)return;
            if(result instanceof TdApi.Chat){TdApi.Chat chat=(TdApi.Chat)result;chats.put(chat.id,chat);}
            hydrate(ids,next,token,finished);
        });
    }
    private void assign(int token){
        if(token!=generation)return;
        JSONObject saved;
        try{saved=new JSONObject(prefs.getString("binding_"+accountId,"{}"));}catch(Exception e){saved=new JSONObject();}
        int found=0;
        for(Source source:sources.values()){
            source.candidates.clear();source.chatId=0;source.title="";
            for(TdApi.Chat chat:chats.values())if(TelegramCatalog.group(chat)&&TelegramCatalog.consoleFor(chat.title)==source.console)source.candidates.add(chat);
            long existing=saved.optLong(source.console.name(),0);
            if(existing!=0&&chats.containsKey(existing)&&TelegramCatalog.group(chats.get(existing))&&(TelegramCatalog.consoleFor(chats.get(existing).title)==null||TelegramCatalog.consoleFor(chats.get(existing).title)==source.console)){source.chatId=existing;source.title=chats.get(existing).title;}
            else if(source.candidates.size()==1){source.chatId=source.candidates.get(0).id;source.title=source.candidates.get(0).title;}
            if(source.console==Console.GBA)for(TdApi.Chat candidate:source.candidates)if(candidate.title.replaceAll("[^a-zA-Z0-9]","").equalsIgnoreCase("DDROMSGBA")){source.chatId=candidate.id;source.title=candidate.title;}
            source.issue=source.chatId!=0?T.t("Asignado"):source.candidates.size()>1?T.t("Elige el grupo correcto"):T.t("Sin grupo asignado");
            if(source.chatId!=0)found++;
        }
        persistBindings();discovering=false;status=found+T.t(" consolas con grupo asignado");publish(false);
        if(found>0)sync();else drainRefresh();
    }
    /** Channel assignments (console -> chat), for the library sync. */
    JSONObject bindingsJson(){try{return new JSONObject(prefs.getString("binding_"+accountId,"{}"));}catch(Exception e){return new JSONObject();}}
    /** Assignments made on your other devices: saved, then the channels are looked up again. */
    void syncBindings(JSONObject merged){
        if(accountId==0)return;
        JSONObject cur=bindingsJson();boolean diff=false;
        try{java.util.Iterator<String> it=merged.keys();while(it.hasNext()){String k=it.next();long v=merged.optLong(k);if(v!=0&&cur.optLong(k)!=v){cur.put(k,v);diff=true;}}}catch(Exception ignored){}
        if(!diff)return;
        prefs.edit().putString("binding_"+accountId,cur.toString()).apply();
        rediscover(0);
    }
    private void rediscover(int tries){
        if(!ready())return;
        if(discovering||syncing){if(tries<20)main.postDelayed(()->rediscover(tries+1),30000);return;}
        discover();
    }
    private void persistBindings(){
        JSONObject value=new JSONObject();try{for(Source s:sources.values())if(s.chatId!=0)value.put(s.console.name(),s.chatId);}catch(Exception ignored){ }
        prefs.edit().putString("binding_"+accountId,value.toString()).apply();
    }
    List<TdApi.Chat> choices(Console c){
        Source source=sources.get(c);List<TdApi.Chat> result=new ArrayList<>();
        if(source.candidates.size()>1)result.addAll(source.candidates);
        else for(TdApi.Chat chat:chats.values())if(TelegramCatalog.group(chat)&&TelegramCatalog.selectable(chat.title))result.add(chat);
        result.sort((a,b)->a.title.compareToIgnoreCase(b.title));return result;
    }
    void bind(Console c,long id){
        if(stage!=Stage.READY||syncing||discovering)return;TdApi.Chat chat=chats.get(id);
        if(chat==null||!TelegramCatalog.group(chat)||!TelegramCatalog.selectable(chat.title))return;
        for(Source other:sources.values())if(other.console!=c&&other.chatId==id){error=T.t("Ese grupo ya está asignado a ")+other.console.title+".";publish(false);return;}
        Source source=sources.get(c);source.chatId=id;source.title=chat.title;source.issue=T.t("Asignado");persistBindings();error="";publish(false);
    }
    /** "Canal" or "Grupo", plus the file count when a scan has counted it — tells look-alike channels apart. */
    String describe(TdApi.Chat chat){
        boolean channel=chat.type instanceof TdApi.ChatTypeSupergroup&&((TdApi.ChatTypeSupergroup)chat.type).isChannel;
        Integer n=fileCounts.get(chat.id);
        return (channel?T.t("Canal"):T.t("Grupo"))+(n!=null?" · "+n+T.t(" archivos"):"");
    }
    /** Clears every console's channel and the Telegram games list (games on the phone stay). */
    void clearAssignments(){
        if(syncing||discovering)return;
        for(Source s:sources.values()){s.chatId=0;s.title="";s.issue=T.t("Sin grupo asignado");s.candidates.clear();}
        persistBindings();new Library(context).clearTelegram();
        error="";status=T.t("Asignaciones borradas. Pulsa Escanear todos los canales para volver a asignarlos.");publish(true);
    }
    /**
     * Looks at every channel and group the account is in, counts the game files in the ones named after a console,
     * gives each console the one with the most files (a channel wins a tie with its discussion group), then loads the catalog.
     */
    void scanAll(){
        if(stage!=Stage.READY||accountId==0||discovering||syncing)return;
        discovering=true;error="";status=T.t("Escaneando todos tus canales…");
        int token=++generation;publish(false);
        loadList(new TdApi.ChatListMain(),0,token,()->loadList(new TdApi.ChatListArchive(),0,token,()->{
            List<TdApi.Chat> named=new ArrayList<>();
            for(TdApi.Chat c:chats.values())if(TelegramCatalog.group(c)&&TelegramCatalog.consoleFor(c.title)!=null)named.add(c);
            countFiles(named,0,token);
        }));
    }
    private void countFiles(List<TdApi.Chat> list,int i,int token){
        if(token!=generation||!discovering)return;
        if(i>=list.size()){chooseBest(list,token);return;}
        TdApi.Chat chat=list.get(i);Console console=TelegramCatalog.consoleFor(chat.title);
        status=T.t("Escaneando ")+chat.title+" ("+(i+1)+"/"+list.size()+")";publish(false);
        send(new TdApi.SearchChatMessages(chat.id,null,"",null,0,0,100,new TdApi.SearchMessagesFilterDocument()),r->{
            if(token!=generation||!discovering)return;
            int games=0;
            if(r instanceof TdApi.FoundChatMessages){
                TdApi.FoundChatMessages page=(TdApi.FoundChatMessages)r;
                for(TdApi.Message m:page.messages)if(TelegramCatalog.game(accountId,console,m)!=null)games++;
                // The first page is a sample; scale it up to the channel's total of files.
                if(page.messages.length>0&&page.totalCount>page.messages.length)games=(int)Math.round((double)games*page.totalCount/page.messages.length);
            }
            fileCounts.put(chat.id,games);
            countFiles(list,i+1,token);
        });
    }
    private void chooseBest(List<TdApi.Chat> list,int token){
        if(token!=generation)return;
        int found=0;StringBuilder empty=new StringBuilder();
        for(Source source:sources.values()){
            source.candidates.clear();TdApi.Chat best=null;int bestCount=0;
            for(TdApi.Chat c:list){
                if(TelegramCatalog.consoleFor(c.title)!=source.console)continue;
                source.candidates.add(c);
                int n=fileCounts.containsKey(c.id)?fileCounts.get(c.id):0;
                boolean channel=c.type instanceof TdApi.ChatTypeSupergroup&&((TdApi.ChatTypeSupergroup)c.type).isChannel;
                boolean bestChannel=best!=null&&best.type instanceof TdApi.ChatTypeSupergroup&&((TdApi.ChatTypeSupergroup)best.type).isChannel;
                if(n>0&&(best==null||n>bestCount||(n==bestCount&&channel&&!bestChannel))){best=c;bestCount=n;}
            }
            if(best!=null){source.chatId=best.id;source.title=best.title;source.issue=T.t("Asignado");found++;}
            else{source.chatId=0;source.title="";source.issue=source.candidates.isEmpty()?T.t("Sin grupo asignado"):T.t("Canal sin juegos");}
        }
        persistBindings();discovering=false;
        status=found+T.t(" consolas asignadas automáticamente");publish(false);
        if(found>0)sync();
    }
    void unbind(Console c){if(syncing||discovering)return;Source s=sources.get(c);s.chatId=0;s.title="";s.issue=T.t("Sin grupo asignado");persistBindings();publish(false);}
    void sync(){
        if(stage!=Stage.READY||accountId==0||discovering||syncing)return;
        List<Source> bound=new ArrayList<>();for(Source s:sources.values())if(s.chatId!=0)bound.add(s);
        if(bound.isEmpty()){error=T.t("No hay grupos asignados. Elige las fuentes de tus consolas.");publish(false);return;}
        syncing=true;error="";int token=++generation;
        history(bound,0,0,new HashSet<>(),new ArrayList<>(),token);
    }
    void refresh(Console console){
        if(console==null){sync();return;}
        refreshQueue.add(console);
        if(stage==Stage.READY)drainRefresh();
    }
    private void drainRefresh(){
        if(stage!=Stage.READY||syncing||discovering||refreshQueue.isEmpty())return;
        Console console=refreshQueue.iterator().next();Source source=sources.get(console);
        if(source.chatId==0){
            // Re-discover exact aliases, including newly introduced GBA/GBC/MAME groups.
            List<TdApi.Chat> matches=new ArrayList<>();for(TdApi.Chat chat:chats.values())if(TelegramCatalog.group(chat)&&TelegramCatalog.consoleFor(chat.title)==console)matches.add(chat);
            if(matches.size()==1){source.chatId=matches.get(0).id;source.title=matches.get(0).title;source.issue=T.t("Asignado");persistBindings();}
            if(source.chatId==0){refreshQueue.remove(console);status=console.title+T.t(": revisa el grupo en Fuentes");publish(false);drainRefresh();return;}
        }
        refreshQueue.remove(console);syncing=true;error="";
        List<Game> retained=new ArrayList<>();for(Game g:new Library(context).games)if(g.telegramAccount==accountId&&g.console!=console)retained.add(g);
        List<Source> one=new ArrayList<>();one.add(source);history(one,0,0,new HashSet<>(),retained,++generation);
    }
    private void history(List<Source> bound,int index,long cursor,Set<Long> seen,List<Game> games,int token){
        if(token!=generation||!syncing)return;
        if(index>=bound.size()){
            try{new Library(context).replaceTelegram(games);status=T.t("Catálogo actualizado: ")+games.size()+T.t(" juegos");error="";syncing=false;publish(true);main.post(this::drainRefresh);}
            catch(Exception e){syncing=false;error=T.t("No se pudo guardar el catálogo. Se conservó la biblioteca anterior.");publish(false);}return;
        }
        if(games.size()>=50000||seen.size()>=100000){syncing=false;error=T.t("El grupo supera la capacidad de esta versión. Se conservó el catálogo anterior.");publish(false);return;}
        Source source=bound.get(index);status=T.t("Leyendo ")+source.console.title+" · "+games.size()+T.t(" juegos encontrados");publish(false);
        // Asks Telegram's servers for the group's files page by page (a member who just joined has nothing cached,
        // so reading the local chat history could come back empty).
        send(new TdApi.SearchChatMessages(source.chatId,null,"",null,cursor,0,100,new TdApi.SearchMessagesFilterDocument()),object->{
            if(token!=generation||!syncing)return;
            if(object instanceof TdApi.Error){syncing=false;fail((TdApi.Error)object);return;}
            if(!(object instanceof TdApi.FoundChatMessages)){syncing=false;error=T.t("Telegram no devolvió un historial válido.");publish(false);return;}
            TdApi.FoundChatMessages page=(TdApi.FoundChatMessages)object;
            int before=games.size();
            for(TdApi.Message message:page.messages){
                if(!seen.add(message.id))continue;
                Game game=TelegramCatalog.game(accountId,source.console,message);if(game!=null)games.add(game);
            }
            if(page.messages.length==0||page.nextFromMessageId==0){
                if(seen.isEmpty())checkHiddenHistory(source);
                history(bound,index+1,0,new HashSet<>(),games,token);
            }
            else history(bound,index,page.nextFromMessageId,seen,games,token);
        });
    }
    /** A group with no files visible: if it hides old messages from new members, say how to fix it. */
    private void checkHiddenHistory(Source source){
        TdApi.Chat chat=chats.get(source.chatId);
        if(chat==null||!(chat.type instanceof TdApi.ChatTypeSupergroup)||((TdApi.ChatTypeSupergroup)chat.type).isChannel)return;   // channels always show their full history
        long sg=((TdApi.ChatTypeSupergroup)chat.type).supergroupId;
        send(new TdApi.GetSupergroupFullInfo(sg),r->{
            if(r instanceof TdApi.SupergroupFullInfo&&!((TdApi.SupergroupFullInfo)r).isAllHistoryAvailable){
                error=source.title+T.t(": este grupo oculta los mensajes anteriores a los nuevos miembros. El dueño debe abrir el grupo en Telegram > Editar > Historial para nuevos miembros > Visible.");
                publish(false);
            }
        });
    }
    void cancelSync(){if(syncing||discovering){generation++;syncing=false;discovering=false;status=T.t("Actualización cancelada. Se conservó el catálogo anterior.");publish(false);}}
    void inspectFile(Game game){if(stage==Stage.READY&&game.telegramAccount==accountId&&game.fileId>0){watchedFiles.add(game.fileId);send(new TdApi.GetFile(game.fileId),r->{if(r instanceof TdApi.File)fileUpdated((TdApi.File)r);});}}
    TdApi.File file(Game game){TdApi.File f=files.get(game.fileId);return f!=null&&f.local.isDownloadingCompleted&&!new File(f.local.path).isFile()?null:f;}
    boolean owns(Game game){Source s=sources.get(game.console);return s!=null&&stage==Stage.READY&&game.telegramAccount==accountId&&s.chatId==game.chatId&&game.fileId>0;}
    void download(Game game){
        if(deletingFiles.contains(game.fileId)){playAfterDelete.put(game.fileId,game);return;}
        if(!owns(game)){error=T.t("Conecta la cuenta y el grupo de este juego antes de jugar.");publish(false);return;}
        android.os.StatFs space=new android.os.StatFs(context.getFilesDir().getAbsolutePath());
        if(space.getAvailableBytes()<game.fileSize+64L*1024*1024){error=T.t("No hay suficiente espacio libre en la TV para este archivo.");publish(false);return;}
        requestedDownloads.add(game.fileId);watchedFiles.add(game.fileId);lastDownloadPercent=-1;error="";
        send(new TdApi.GetFile(game.fileId),r->{
            if(r instanceof TdApi.File&&((TdApi.File)r).local.isDownloadingCompleted&&!new File(((TdApi.File)r).local.path).isFile()){
                deletingFiles.add(game.fileId);send(new TdApi.DeleteFile(game.fileId),ignored->{deletingFiles.remove(game.fileId);startDownload(game);});
            }else startDownload(game);
        });
    }
    private void startDownload(Game game){
        if(!requestedDownloads.contains(game.fileId)||!owns(game))return;
        send(new TdApi.DownloadFile(game.fileId,16,0,0,false),r->{
            if(r instanceof TdApi.File)fileUpdated((TdApi.File)r);
            else if(r instanceof TdApi.Error){requestedDownloads.remove(game.fileId);fail((TdApi.Error)r);}
        });
    }
    void cancelDownload(Game game){checked(new TdApi.CancelDownloadFile(game.fileId,false));requestedDownloads.remove(game.fileId);releaseRom(game.fileId,game.telegramAccount);}
    private void fileUpdated(TdApi.File file){
        if(!watchedFiles.contains(file.id))return;
        files.put(file.id,file);
        if(!requestedDownloads.contains(file.id)){publish(false);return;}
        int percent=(int)Math.min(100,file.local.downloadedSize*100/Math.max(1,Math.max(file.size,file.expectedSize)));
        if(file.local.isDownloadingCompleted){requestedDownloads.remove(file.id);status=T.t("Listo para jugar");publish(false);}
        else if(percent!=lastDownloadPercent){lastDownloadPercent=percent;publish(false);}
    }
    /** The app is closing: remove every downloaded game from Telegram's file store too, so nothing stale is left. */
    // ------------------------------------------------------------------ BIN/CUE discs (tracks sent as separate files)
    /** Finds, in the game's group, the files a .cue sheet lists (by exact file name). */
    void findParts(Game game,List<String> names,Done<List<TdApi.File>> callback){
        Done<List<TdApi.File>> cb=once(callback,null);
        TdApi.File[] found=new TdApi.File[names.size()];
        String cueStem=partKey(game.fileName.replaceAll("\\.[A-Za-z0-9]+$",""));
        scanParts(game,names,found,0,0,cueStem,new HashMap<>(),cb);
    }
    /** Names compared loosely (case, spaces, punctuation), since uploads sometimes change them a little. */
    private static String partKey(String name){return name.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9.]","");}
    /** Pages through the group's files (newest first) until every track the .cue lists is found. */
    private void scanParts(Game game,List<String> names,TdApi.File[] found,long from,int pages,String cueStem,Map<String,TdApi.File> byStem,Done<List<TdApi.File>> cb){
        send(new TdApi.SearchChatMessages(game.chatId,null,"",null,from,0,100,new TdApi.SearchMessagesFilterDocument()),r->{
            TdApi.Message[] list=r instanceof TdApi.FoundChatMessages?((TdApi.FoundChatMessages)r).messages:new TdApi.Message[0];
            long next=r instanceof TdApi.FoundChatMessages?((TdApi.FoundChatMessages)r).nextFromMessageId:0;
            for(TdApi.Message m:list){
                if(!(m.content instanceof TdApi.MessageDocument))continue;TdApi.Document d=((TdApi.MessageDocument)m.content).document;
                if(d==null||d.fileName==null)continue;String key=partKey(d.fileName);
                for(int i=0;i<names.size();i++)if(found[i]==null&&key.equals(partKey(names.get(i))))found[i]=d.document;
                // Same name as the .cue with .bin (for a .cue that lists one track under another name).
                if(key.endsWith(".bin")&&key.substring(0,key.length()-4).equals(cueStem))byStem.put("bin",d.document);
            }
            boolean all=true;for(TdApi.File f:found)if(f==null)all=false;
            if(!all&&(list.length==0||next==0||pages>=60)){
                if(names.size()==1&&byStem.containsKey("bin"))found[0]=byStem.get("bin");
                else{for(int i=0;i<found.length;i++)if(found[i]==null){cb.done(null,T.t("Falta un archivo del disco en el grupo: ")+names.get(i));return;}}
                all=true;
            }
            if(!all){scanParts(game,names,found,next,pages+1,cueStem,byStem,cb);return;}
            List<TdApi.File> out=new ArrayList<>();
            for(TdApi.File f:found){watchedFiles.add(f.id);files.put(f.id,f);out.add(f);}
            cb.done(out,null);
        });
    }
    void downloadPart(int fileId){
        requestedDownloads.add(fileId);watchedFiles.add(fileId);
        send(new TdApi.DownloadFile(fileId,16,0,0,false),r->{if(r instanceof TdApi.File)fileUpdated((TdApi.File)r);else if(r instanceof TdApi.Error)fail((TdApi.Error)r);});
    }
    TdApi.File part(int fileId){return files.get(fileId);}

    /** Last check before creating a group: asks Telegram for an existing chat with that exact title. */
    private void searchExisting(String title,java.util.function.Consumer<TdApi.Chat> found){
        send(new TdApi.SearchChats(title,null,20),r->{
            if(!(r instanceof TdApi.Chats)){found.accept(null);return;}
            long[] ids=((TdApi.Chats)r).chatIds;searchExistingAt(ids,0,title,found);
        });
    }
    private void searchExistingAt(long[] ids,int i,String title,java.util.function.Consumer<TdApi.Chat> found){
        if(i>=ids.length){found.accept(null);return;}
        send(new TdApi.GetChat(ids[i]),r->{
            if(r instanceof TdApi.Chat&&norm(((TdApi.Chat)r).title).equals(norm(title))&&TelegramCatalog.group((TdApi.Chat)r)){found.accept((TdApi.Chat)r);return;}
            searchExistingAt(ids,i+1,title,found);
        });
    }

    // ------------------------------------------------------------------ cleanup of empty TD groups
    /** "TD - " groups and channels this account created that hold no files, photos or videos (duplicates). */
    void emptyGroups(Done<List<TdApi.Chat>> callback){
        Done<List<TdApi.Chat>> cb=once(callback,null);
        if(stage!=Stage.READY||accountId==0){cb.done(null,T.t("Conecta TirsoDrive primero."));return;}
        int token=generation;
        loadList(new TdApi.ChatListMain(),0,token,()->loadList(new TdApi.ChatListArchive(),0,token,()->{
            List<TdApi.Chat> candidates=new ArrayList<>();
            long friends=friendsChat();
            for(TdApi.Chat c:chats.values())if(TelegramCatalog.group(c)&&c.title!=null&&norm(c.title).startsWith(norm("TD -"))&&c.id!=friends)candidates.add(c);
            checkEmpty(candidates,0,new ArrayList<>(),cb);
        }));
    }
    private static final TdApi.SearchMessagesFilter[] CONTENT={new TdApi.SearchMessagesFilterDocument(),new TdApi.SearchMessagesFilterPhoto(),new TdApi.SearchMessagesFilterVideo(),new TdApi.SearchMessagesFilterAudio()};
    private void checkEmpty(List<TdApi.Chat> list,int i,List<TdApi.Chat> out,Done<List<TdApi.Chat>> cb){
        if(i>=list.size()){cb.done(out,null);return;}
        TdApi.Chat c=list.get(i);
        send(new TdApi.GetChatMember(c.id,new TdApi.MessageSenderUser(accountId)),m->{
            boolean creator=m instanceof TdApi.ChatMember&&((TdApi.ChatMember)m).status instanceof TdApi.ChatMemberStatusCreator;
            if(!creator){checkEmpty(list,i+1,out,cb);return;}
            countContent(c.id,0,0,total->{if(total==0)out.add(c);checkEmpty(list,i+1,out,cb);});
        });
    }
    private void countContent(long chat,int f,int sum,java.util.function.IntConsumer done){
        if(f>=CONTENT.length){done.accept(sum);return;}
        send(new TdApi.SearchChatMessages(chat,null,"",null,0,0,1,CONTENT[f]),r->{
            // Unknown answer: count it as not empty, so nothing is deleted by mistake.
            int n=r instanceof TdApi.FoundChatMessages?Math.max(((TdApi.FoundChatMessages)r).totalCount,((TdApi.FoundChatMessages)r).messages.length):1;
            if(n>0){done.accept(n);return;}
            countContent(chat,f+1,sum,done);
        });
    }
    void deleteGroups(List<TdApi.Chat> list,Done<Integer> callback){
        Done<Integer> cb=once(callback,0);
        int[] done={0};deleteAt(list,0,done,cb);
    }
    private void deleteAt(List<TdApi.Chat> list,int i,int[] done,Done<Integer> cb){
        if(i>=list.size()){cb.done(done[0],null);return;}
        long id=list.get(i).id;
        send(new TdApi.DeleteChat(id),r->{
            if(r instanceof TdApi.Ok){done[0]++;chats.remove(id);
                SharedPreferences.Editor e=prefs.edit();
                for(String k:new String[]{"shotsChat_"+accountId,"backupChat_"+accountId})if(prefs.getLong(k,0)==id)e.remove(k);
                e.apply();}
            deleteAt(list,i+1,done,cb);
        });
    }

    void releaseAll(){main.post(()->{
        if(client==null)return;
        for(Integer id:new java.util.ArrayList<>(files.keySet())){TdApi.File f=files.get(id);if(f!=null&&f.local.isDownloadingCompleted&&!PhoneGames.isKept(context,f.local.path))send(new TdApi.DeleteFile(id),r->{});}
    });}
    void releaseRom(int fileId,long account){main.post(()->{
        if(fileId<1||account!=accountId||client==null)return;
        deletingFiles.add(fileId);files.remove(fileId);requestedDownloads.remove(fileId);watchedFiles.remove(fileId);
        send(new TdApi.DeleteFile(fileId),result->{deletingFiles.remove(fileId);Game next=playAfterDelete.remove(fileId);publish(false);if(next!=null)download(next);});
    });}


    // ------------------------------------------------------------------ friends (who is online / playing)
    static final String FRIENDS_TITLE="TD - RetroStream - Friends";
    static final String PRESENCE_TAG="#RSPRESENCE";
    static final long ONLINE_WINDOW=150_000L;
    static final class Friend{long userId;String name="";String state="offline",game="",console="";long since,ts;
        boolean online(){return !state.equals("offline")&&System.currentTimeMillis()-ts<ONLINE_WINDOW;}
        boolean playing(){return online()&&state.equals("playing")&&!game.isEmpty();}}
    final Map<Long,Friend> friends=new HashMap<>();
    private final Map<Long,String> userNames=new HashMap<>();
    private Runnable friendsListener;
    private long myPresenceMsg,presenceTemp;
    private String myState="menu",myGame="",myConsole="";private long mySince;
    private boolean menuVisible,gameVisible,playingIsolated,heartbeatRunning,wasActive;
    void friendsListener(Runnable r){friendsListener=r;}
    private void friendsChanged(){if(friendsListener!=null)friendsListener.run();}
    /** A t.me link to a game's message (opens in Telegram for anyone in that channel). */
    void messageLink(Game game,Done<String> callback){
        Done<String> cb=once(callback,null);
        if(stage!=Stage.READY||game.chatId==0){cb.done(null,T.t("Conecta TirsoDrive primero."));return;}
        send(new TdApi.GetMessageLink(game.chatId,game.messageId,0,0,null,false,false),r->{
            if(r instanceof TdApi.MessageLink)cb.done(((TdApi.MessageLink)r).link,null);
            else cb.done(null,r instanceof TdApi.Error?((TdApi.Error)r).message:T.t("No se pudo crear el enlace."));
        });
    }
    /** Posts a message in the friends group. */
    void tellFriends(String text,Done<Boolean> callback){
        Done<Boolean> cb=once(callback,false);long chat=friendsChat();
        if(chat==0||stage!=Stage.READY){cb.done(false,T.t("Primero crea o únete al grupo de amigos."));return;}
        TdApi.InputMessageText content=new TdApi.InputMessageText(new TdApi.FormattedText(text,new TdApi.TextEntity[0]),null,false);
        send(new TdApi.SendMessage(chat,null,null,null,null,content),r->cb.done(r instanceof TdApi.Message,r instanceof TdApi.Error?((TdApi.Error)r).message:null));
    }
    /** Sends a picture (a screenshot) to the friends group. */
    void sendPhotoToFriends(String path,int w,int h,String caption,Done<Boolean> callback){
        Done<Boolean> cb=once(callback,false);long chat=friendsChat();
        if(chat==0||stage!=Stage.READY){cb.done(false,T.t("Primero crea o únete al grupo de amigos."));return;}
        TdApi.InputMessagePhoto content=new TdApi.InputMessagePhoto(new TdApi.InputPhoto(new TdApi.InputFileLocal(path),null,null,new int[0],w,h),
            new TdApi.FormattedText(caption,new TdApi.TextEntity[0]),false,null,false);
        send(new TdApi.SendMessage(chat,null,null,null,null,content),r->cb.done(r instanceof TdApi.Message,r instanceof TdApi.Error?((TdApi.Error)r).message:null));
    }
    long friendsChat(){return prefs.getLong("friendsChat_"+accountId,0);}
    String friendsLink(){return prefs.getString("friendsLink_"+accountId,"");}
    boolean shareActivity(){return prefs.getBoolean("friendsShare",true);}
    void shareActivity(boolean on){prefs.edit().putBoolean("friendsShare",on).apply();if(on)postPresence();else{myState="offline";postPresence();myState=menuVisible?"menu":"offline";}friendsChanged();}
    int friendsOnline(){int n=0;for(Friend f:friends.values())if(f.userId!=accountId&&f.online())n++;return n;}
    private TdApi.Chat findFriendsChat(){
        long saved=friendsChat();TdApi.Chat c=saved!=0?chats.get(saved):null;if(c!=null)return c;
        for(TdApi.Chat chat:chats.values())if(TelegramCatalog.group(chat)&&norm(chat.title).equals(norm(FRIENDS_TITLE)))return chat;
        return null;
    }
    private void friendsReady(long chatId,String link){
        prefs.edit().remove("friendsLeft_"+accountId).putLong("friendsChat_"+accountId,chatId).putString("friendsLink_"+accountId,link==null?"":link).apply();
        friends.clear();myPresenceMsg=0;loadFriends();startHeartbeat();friendsChanged();
    }
    /** Creates the private friends group (or reuses the one that already exists) and its invite link. */
    void friendsCreate(Done<String> callback){
        Done<String> cb=once(callback,"");
        if(stage!=Stage.READY||accountId==0){cb.done("",T.t("Conecta TirsoDrive primero."));return;}
        TdApi.Chat found=findFriendsChat();
        if(found!=null){friendsInvite(found.id,cb);return;}
        send(new TdApi.CreateNewSupergroupChat(FRIENDS_TITLE,false,false,"RetroStream · amigos conectados. No borres este grupo.",null,0,false),r->{
            if(r instanceof TdApi.Chat){TdApi.Chat chat=(TdApi.Chat)r;chats.put(chat.id,chat);friendsInvite(chat.id,cb);}
            else cb.done("",errorText(r));
        });
    }
    private void friendsInvite(long chatId,Done<String> cb){
        send(new TdApi.CreateChatInviteLink(chatId,"RetroStream",0,0,false),r->{
            if(r instanceof TdApi.ChatInviteLink){String link=((TdApi.ChatInviteLink)r).inviteLink;friendsReady(chatId,link);cb.done(link,null);}
            else cb.done("",errorText(r));
        });
    }
    /** Joins the friends group with an invite link a friend sent. */
    void friendsJoin(String link,Done<Long> callback){
        Done<Long> cb=once(callback,0L);
        link=link.trim();
        if(!link.contains("t.me/")&&!link.contains("telegram.me/")){cb.done(0L,T.t("Ese enlace no es de Telegram."));return;}
        send(new TdApi.JoinChatByInviteLink(link),r->{
            if(r instanceof TdApi.Chat){TdApi.Chat chat=(TdApi.Chat)r;chats.put(chat.id,chat);friendsReady(chat.id,"");cb.done(chat.id,null);}
            else cb.done(0L,errorText(r));
        });
    }
    void friendsLeave(){friendsLookedUp=true;prefs.edit().putBoolean("friendsLeft_"+accountId,true).remove("friendsChat_"+accountId).remove("friendsLink_"+accountId).apply();friends.clear();myPresenceMsg=0;friendsChanged();}
    private static String line(String text,String key){
        for(String l:text.split("\n")){int i=l.indexOf(':');if(i>0&&l.substring(0,i).equals(key))return l.substring(i+1).trim();}
        return "";
    }
    private void presenceMessage(TdApi.Message m){
        if(m==null||m.chatId!=friendsChat()||!(m.content instanceof TdApi.MessageText)||!(m.senderId instanceof TdApi.MessageSenderUser))return;
        String text=((TdApi.MessageText)m.content).text.text;if(!text.startsWith(PRESENCE_TAG))return;
        long user=((TdApi.MessageSenderUser)m.senderId).userId;
        if(user==accountId){myPresenceMsg=m.id;}
        Friend f=friends.get(user);if(f==null){f=new Friend();f.userId=user;friends.put(user,f);}
        f.state=line(text,"state");if(f.state.isEmpty())f.state="offline";f.game=line(text,"game");f.console=line(text,"console");
        try{f.ts=Long.parseLong(line(text,"ts"));}catch(NumberFormatException e){f.ts=(long)m.date*1000;}
        try{f.since=Long.parseLong(line(text,"since"));}catch(NumberFormatException e){f.since=f.ts;}
        String n=userNames.get(user);if(n!=null)f.name=n;
        else send(new TdApi.GetUser(user),r->{if(r instanceof TdApi.User){TdApi.User u=(TdApi.User)r;String full=(u.firstName+" "+u.lastName).trim();userNames.put(user,full);Friend x=friends.get(user);if(x!=null)x.name=full;friendsChanged();}});
    }
    /** Reads every friend's status message from the group. */
    void loadFriends(){
        long chat=friendsChat();if(chat==0||stage!=Stage.READY)return;
        pageFriends(chat,0,0);loadMembers(chat);
    }
    private void pageFriends(long chat,long from,int page){
        send(new TdApi.GetChatHistory(chat,from,0,100,false),r->{
            if(!(r instanceof TdApi.Messages))return;
            TdApi.Message[] list=((TdApi.Messages)r).messages;
            if(list==null||list.length==0){friendsChanged();return;}
            long oldest=from;
            for(TdApi.Message m:list){
                Friend existing=m.senderId instanceof TdApi.MessageSenderUser?friends.get(((TdApi.MessageSenderUser)m.senderId).userId):null;
                if(existing==null||existing.ts<=0)presenceMessage(m);
                socialMessage(m);
                oldest=m.id;
            }
            if(page<3)pageFriends(chat,oldest,page+1);else friendsChanged();
        });
    }
    // ------------------------------------------------------------------ recommendations and shared collections (friends group)
    static final String REC_TAG="#RSREC",COL_TAG="#RSCOL";
    /** A game a friend recommended (one tap, no message). */
    static final class Rec{long msgId,from;String fromName="",gameId="",title="",console="",cover="";long ts;}
    /** A collection a friend shared: games as {console, title, cover, id}. */
    static final class SharedCol{long msgId,owner;String ownerName="",name="";long ts;final List<String[]> games=new ArrayList<>();}
    final Map<Long,Rec> recs=new HashMap<>();
    final Map<Long,SharedCol> sharedCols=new HashMap<>();
    private String nameOf(long user){
        String n=userNames.get(user);if(n!=null)return n;
        userNames.put(user,"");
        send(new TdApi.GetUser(user),r->{if(r instanceof TdApi.User){TdApi.User u=(TdApi.User)r;String full=(u.firstName+" "+u.lastName).trim();userNames.put(user,full);
            Friend x=friends.get(user);if(x!=null)x.name=full;for(Rec c:recs.values())if(c.from==user)c.fromName=full;for(SharedCol c:sharedCols.values())if(c.owner==user)c.ownerName=full;friendsChanged();}});
        return "";
    }
    private void socialMessage(TdApi.Message m){
        assistMessage(m);
        if(m==null||m.chatId!=friendsChat()||!(m.content instanceof TdApi.MessageText)||!(m.senderId instanceof TdApi.MessageSenderUser))return;
        String text=((TdApi.MessageText)m.content).text.text;long user=((TdApi.MessageSenderUser)m.senderId).userId;
        long ts;try{ts=Long.parseLong(line(text,"ts"));}catch(NumberFormatException e){ts=(long)m.date*1000;}
        if(text.startsWith(REC_TAG)){
            Rec r=new Rec();r.msgId=m.id;r.from=user;r.fromName=nameOf(user);r.gameId=line(text,"id");r.title=line(text,"title");r.console=line(text,"console");r.cover=line(text,"cover");r.ts=ts;
            if(!r.title.isEmpty())recs.put(m.id,r);
        }else if(text.startsWith(COL_TAG)){
            SharedCol c=new SharedCol();c.msgId=m.id;c.owner=user;c.ownerName=nameOf(user);c.name=line(text,"name");c.ts=ts;
            for(String l:text.split("\n"))if(l.startsWith("g:")){String[] p=l.substring(2).split("\\|",-1);if(p.length>=2)c.games.add(new String[]{p[0],p[1],p.length>2?p[2]:"",p.length>3?p[3]:""});}
            if(!c.name.isEmpty()){for(java.util.Iterator<SharedCol> it=sharedCols.values().iterator();it.hasNext();){SharedCol o=it.next();if(o.owner==user&&o.name.equals(c.name)&&o.msgId!=m.id){if(o.msgId>m.id)return;it.remove();}}sharedCols.put(m.id,c);}
        }
    }
    private void socialDeleted(long[] ids){for(long id:ids){recs.remove(id);sharedCols.remove(id);}assistDeleted(ids);}

    // ------------------------------------------------------------------ friend assist (friends group, "Assist" messages)
    // #RSASSIST (zip of the save, from the one asking) · #RSTAKE (a friend is helping) · #RSDONE (zip of the save after helping)
    // When the one asking continues (or cancels), their request is deleted; then each device deletes its own messages for it.
    static final String ASSIST_TAG="#RSASSIST",TAKE_TAG="#RSTAKE",DONE_TAG="#RSDONE";
    static final class Assist{String req="",gameId="",title="",console="",cover="";long msgId,from,ts,takenBy,takeMsg,doneMsg,doneBy,doneTs;int fileId,doneFileId;String fromName="",helperName="";
        boolean open(){return msgId!=0&&takenBy==0;}}
    final Map<String,Assist> assists=new HashMap<>();
    /** Requests that ended on this run (their local folders can be removed). */
    final Set<String> assistGone=new HashSet<>();
    private Assist assistFor(String req){Assist a=assists.get(req);if(a==null){a=new Assist();a.req=req;assists.put(req,a);}return a;}
    private void assistMessage(TdApi.Message m){
        if(m==null||m.chatId!=friendsChat()||m.chatId==0||!(m.senderId instanceof TdApi.MessageSenderUser))return;
        long user=((TdApi.MessageSenderUser)m.senderId).userId;String text;int fileId=0;
        if(m.content instanceof TdApi.MessageText)text=((TdApi.MessageText)m.content).text.text;
        else if(m.content instanceof TdApi.MessageDocument){TdApi.MessageDocument d=(TdApi.MessageDocument)m.content;text=d.caption==null?"":d.caption.text;if(d.document!=null&&d.document.document!=null)fileId=d.document.document.id;}
        else return;
        String req=line(text,"req");if(req.isEmpty())return;
        long ts;try{ts=Long.parseLong(line(text,"ts"));}catch(NumberFormatException e){ts=(long)m.date*1000;}
        if(text.startsWith(ASSIST_TAG)&&fileId!=0){
            if(System.currentTimeMillis()-ts>7L*86_400_000L)return;
            Assist a=assistFor(req);a.msgId=m.id;a.from=user;a.fromName=nameOf(user);a.fileId=fileId;a.ts=ts;
            a.gameId=line(text,"id");a.title=line(text,"title");a.console=line(text,"console");a.cover=line(text,"cover");
        }else if(text.startsWith(TAKE_TAG)){
            Assist a=assistFor(req);if(a.takeMsg==0||m.id<a.takeMsg){a.takeMsg=m.id;a.takenBy=user;a.helperName=nameOf(user);}
        }else if(text.startsWith(DONE_TAG)&&fileId!=0){
            Assist a=assistFor(req);if(m.id>a.doneMsg){a.doneMsg=m.id;a.doneBy=user;a.doneFileId=fileId;a.doneTs=ts;a.helperName=nameOf(user);}
        }
        assistNotify(assists.get(req));
    }
    /** A short notice, once: a friend needs help (recent requests only), or a friend finished helping you. */
    private void assistNotify(Assist a){
        if(a==null||a.msgId==0)return;
        Set<String> seen=new HashSet<>(prefs.getStringSet("assistNotified",new HashSet<>()));
        String key;String text;
        if(a.from==accountId&&a.doneMsg!=0&&System.currentTimeMillis()-a.doneTs<86_400_000L){key="d"+a.req;text=(a.helperName.isEmpty()?T.t("Tu amigo"):a.helperName)+T.t(" terminó de ayudarte con ")+a.title+T.t(". Abre Amigos y toca Continuar.");}
        else if(a.from!=accountId&&a.takenBy==0&&System.currentTimeMillis()-a.ts<15*60_000L){key="r"+a.req;text=(a.fromName.isEmpty()?T.t("Un amigo"):a.fromName)+T.t(" necesita ayuda con ")+a.title;}
        else return;
        if(!seen.add(key))return;
        if(seen.size()>200)seen.clear();
        prefs.edit().putStringSet("assistNotified",seen).apply();
        android.widget.Toast.makeText(context,text,android.widget.Toast.LENGTH_LONG).show();
    }
    private void assistDeleted(long[] ids){
        for(long id:ids)for(Assist a:new ArrayList<>(assists.values())){
            if(a.msgId==id){assists.remove(a.req);assistGone.add(a.req);
                // The request is over: my own "helping" and "done" messages for it go too.
                List<Long> mine=new ArrayList<>();if(a.takenBy==accountId&&a.takeMsg!=0)mine.add(a.takeMsg);if(a.doneBy==accountId&&a.doneMsg!=0)mine.add(a.doneMsg);
                if(!mine.isEmpty()){long[] l=new long[mine.size()];for(int i=0;i<l.length;i++)l[i]=mine.get(i);checked(new TdApi.DeleteMessages(friendsChat(),l,true));}
            }else if(a.takeMsg==id){a.takeMsg=0;a.takenBy=0;}
            else if(a.doneMsg==id){a.doneMsg=0;a.doneFileId=0;a.doneBy=0;}
        }
    }
    /** Requests that can be shown: the request message is there (not just a "helping" message). */
    List<Assist> assistList(){List<Assist> out=new ArrayList<>();for(Assist a:assists.values())if(a.msgId!=0)out.add(a);out.sort((x,y)->Long.compare(y.ts,x.ts));return out;}
    private void sendDoc(long chat,File zip,String caption,Done<Long> cb){
        TdApi.InputMessageDocument content=new TdApi.InputMessageDocument(new TdApi.InputDocument(new TdApi.InputFileLocal(zip.getAbsolutePath()),null,true),new TdApi.FormattedText(caption,new TdApi.TextEntity[0]));
        send(new TdApi.SendMessage(chat,null,null,null,null,content),r->{if(r instanceof TdApi.Message)pendingUploads.put(((TdApi.Message)r).id,cb);else cb.done(0L,errorText(r));});
    }
    /** "Ask a friend for help": the zip of my save goes to the friends group. */
    void askHelp(Game g,File zip,Done<Boolean> callback){
        Done<Boolean> cb=once(callback,false);long chat=friendsChat();
        if(chat==0||!ready()){cb.done(false,T.t("Primero crea o únete al grupo de amigos."));return;}
        String req=Long.toString(System.currentTimeMillis(),36)+Long.toString(accountId%1296,36);
        String caption=ASSIST_TAG+"\nreq:"+req+"\nid:"+g.id+"\ntitle:"+clip(g.title)+"\nconsole:"+g.console.name()+"\ncover:"+clip(g.coverName)+"\nts:"+System.currentTimeMillis();
        sendDoc(chat,zip,caption,(id,e)->cb.done(id!=null&&id>0,e));
    }
    /** "Help": tells everyone I'm on it, then downloads their save. */
    void takeAssist(Assist a,Done<File> callback){
        Done<File> cb=once(callback,null);long chat=friendsChat();
        if(chat==0||!ready()){cb.done(null,T.t("Conecta TirsoDrive primero."));return;}
        Runnable download=()->send(new TdApi.DownloadFile(a.fileId,32,0,0,true),r->{
            if(r instanceof TdApi.File&&((TdApi.File)r).local.isDownloadingCompleted)cb.done(new File(((TdApi.File)r).local.path),null);else cb.done(null,errorText(r));});
        if(a.takenBy==accountId){download.run();return;}
        String text=TAKE_TAG+"\nreq:"+a.req+"\nts:"+System.currentTimeMillis();
        send(new TdApi.SendMessage(chat,null,null,null,null,new TdApi.InputMessageText(new TdApi.FormattedText(text,new TdApi.TextEntity[0]),null,false)),r->{
            if(r instanceof TdApi.Message){a.takenBy=accountId;a.takeMsg=((TdApi.Message)r).id;friendsChanged();download.run();}else cb.done(null,errorText(r));
        });
    }
    /** "Send back": the save after helping goes to the friends group. */
    void sendBack(Assist a,File zip,Done<Boolean> callback){
        Done<Boolean> cb=once(callback,false);long chat=friendsChat();
        if(chat==0||!ready()){cb.done(false,T.t("Conecta TirsoDrive primero."));return;}
        sendDoc(chat,zip,DONE_TAG+"\nreq:"+a.req+"\nts:"+System.currentTimeMillis(),(id,e)->{if(id!=null&&id>0){a.doneBy=accountId;a.doneMsg=id;friendsChanged();}cb.done(id!=null&&id>0,e);});
    }
    void downloadAssistResult(Assist a,Done<File> callback){
        Done<File> cb=once(callback,null);
        send(new TdApi.DownloadFile(a.doneFileId,32,0,0,true),r->{
            if(r instanceof TdApi.File&&((TdApi.File)r).local.isDownloadingCompleted)cb.done(new File(((TdApi.File)r).local.path),null);else cb.done(null,errorText(r));});
    }
    /** The one asking: done (or cancelled). Deleting the request tells the helpers' devices to clean up. */
    void closeAssist(Assist a){
        if(a.from!=accountId||a.msgId==0)return;
        List<Long> ids=new ArrayList<>();ids.add(a.msgId);
        long[] l=new long[ids.size()];for(int i=0;i<l.length;i++)l[i]=ids.get(i);
        assists.remove(a.req);assistGone.add(a.req);checked(new TdApi.DeleteMessages(friendsChat(),l,true));friendsChanged();
    }
    /** Everyone in the friends group (so friends who never opened RetroStream yet also show, as offline). */
    private void loadMembers(long chat){
        TdApi.Chat c=chats.get(chat);
        if(c==null||!(c.type instanceof TdApi.ChatTypeSupergroup))return;
        send(new TdApi.GetSupergroupMembers(((TdApi.ChatTypeSupergroup)c.type).supergroupId,null,0,200),r->{
            if(!(r instanceof TdApi.ChatMembers))return;
            for(TdApi.ChatMember m:((TdApi.ChatMembers)r).members){
                if(!(m.memberId instanceof TdApi.MessageSenderUser))continue;long user=((TdApi.MessageSenderUser)m.memberId).userId;
                if(friends.containsKey(user))continue;
                Friend f=new Friend();f.userId=user;f.name=nameOf(user);friends.put(user,f);
            }
            friendsChanged();
        });
    }
    private static String clip(String s){return s==null?"":s.replace("\n"," ").replace("|","/").trim();}
    /** Recommends a game to the friends group: one tap. */
    void recommend(Game g,Done<Boolean> callback){
        Done<Boolean> cb=once(callback,false);long chat=friendsChat();
        if(chat==0||!ready()){cb.done(false,T.t("Primero crea o únete al grupo de amigos."));return;}
        String text=REC_TAG+"\nid:"+g.id+"\ntitle:"+clip(g.title)+"\nconsole:"+g.console.name()+"\ncover:"+clip(g.coverName)+"\nts:"+System.currentTimeMillis();
        TdApi.InputMessageText content=new TdApi.InputMessageText(new TdApi.FormattedText(text,new TdApi.TextEntity[0]),null,false);
        send(new TdApi.SendMessage(chat,null,null,null,null,content),r->cb.done(r instanceof TdApi.Message,r instanceof TdApi.Error?errorText(r):null));
    }
    /** My shared collection with this name, if any. */
    SharedCol mySharedCol(String name){for(SharedCol c:sharedCols.values())if(c.owner==accountId&&c.name.equals(name))return c;return null;}
    private String colText(String name,List<Game> games){
        StringBuilder b=new StringBuilder(COL_TAG).append("\nname:").append(clip(name)).append("\nts:").append(System.currentTimeMillis());
        for(Game g:games){String l="\ng:"+g.console.name()+"|"+clip(g.title)+"|"+clip(g.coverName)+"|"+g.id;if(b.length()+l.length()>4000)break;b.append(l);}
        return b.toString();
    }
    /** Shares one of my collections with the friends group (or updates it when it's already shared). */
    void shareCollection(String name,List<Game> games,Done<Boolean> callback){
        Done<Boolean> cb=once(callback,false);long chat=friendsChat();
        if(chat==0||!ready()){cb.done(false,T.t("Primero crea o únete al grupo de amigos."));return;}
        TdApi.InputMessageText content=new TdApi.InputMessageText(new TdApi.FormattedText(colText(name,games),new TdApi.TextEntity[0]),null,false);
        SharedCol mine=mySharedCol(name);
        if(mine!=null)send(new TdApi.EditMessageText(chat,mine.msgId,null,content),r->{if(r instanceof TdApi.Message)socialMessage((TdApi.Message)r);friendsChanged();cb.done(r instanceof TdApi.Message||(r instanceof TdApi.Error&&((TdApi.Error)r).message.contains("NOT_MODIFIED")),r instanceof TdApi.Error?errorText(r):null);});
        else send(new TdApi.SendMessage(chat,null,null,null,null,content),r->cb.done(r instanceof TdApi.Message,r instanceof TdApi.Error?errorText(r):null));
    }
    /** Keeps my shared collections up to date with what's in them now (quietly; only when something changed). */
    void refreshSharedCollections(Library lib){
        for(SharedCol c:new ArrayList<>(sharedCols.values())){
            if(c.owner!=accountId)continue;
            if(!lib.collections().contains(c.name)){unshareCollection(c.name);continue;}
            Set<String> ids=lib.collection(c.name);Set<String> shared=new HashSet<>();for(String[] g:c.games)shared.add(g[3]);
            if(!ids.equals(shared)){List<Game> list=new ArrayList<>();for(Game g:lib.games)if(ids.contains(g.id))list.add(g);shareCollection(c.name,list,(ok,e)->{});}
        }
    }
    void unshareCollection(String name){
        SharedCol mine=mySharedCol(name);if(mine==null)return;
        sharedCols.remove(mine.msgId);checked(new TdApi.DeleteMessages(friendsChat(),new long[]{mine.msgId},true));friendsChanged();
    }

    private String presenceText(){
        return PRESENCE_TAG+"\nstate:"+myState+(myGame.isEmpty()?"":"\ngame:"+myGame+"\nconsole:"+myConsole)+"\nsince:"+mySince+"\nts:"+System.currentTimeMillis();
    }
    /** Writes my status into my one message in the group (edited in place, so the group never fills up). */
    void postPresence(){
        long chat=friendsChat();if(chat==0||stage!=Stage.READY||accountId==0)return;
        if(!shareActivity()&&!myState.equals("offline"))return;
        TdApi.InputMessageText content=new TdApi.InputMessageText(new TdApi.FormattedText(presenceText(),new TdApi.TextEntity[0]),null,false);
        if(myPresenceMsg!=0){
            send(new TdApi.EditMessageText(chat,myPresenceMsg,null,content),r->{
                if(r instanceof TdApi.Error&&!((TdApi.Error)r).message.contains("NOT_MODIFIED")){myPresenceMsg=0;sendPresence(chat,content);}
            });
        }else sendPresence(chat,content);
    }
    private void sendPresence(long chat,TdApi.InputMessageText content){
        if(presenceTemp!=0)return;
        send(new TdApi.SendMessage(chat,null,null,null,null,content),r->{if(r instanceof TdApi.Message)presenceTemp=((TdApi.Message)r).id;});
    }
    private boolean active(){return menuVisible||gameVisible||(myState.equals("playing")&&playingIsolated&&System.currentTimeMillis()-mySince<4*3600_000L);}
    private void presenceChanged(){
        boolean now=active();
        if(!now){myState="offline";myGame="";myConsole="";postPresence();wasActive=false;return;}
        wasActive=true;startHeartbeat();postPresence();
    }
    void appVisible(boolean visible){menuVisible=visible;if(visible&&myState.equals("offline")){myState="menu";mySince=System.currentTimeMillis();}presenceChanged();if(visible)loadFriends();}
    void gameVisible(boolean visible){gameVisible=visible;presenceChanged();}
    /** The player started a game. */
    void playing(Game game){myState="playing";myGame=game.title;myConsole=game.console.name();mySince=System.currentTimeMillis();playingIsolated=Console.ownProcess(game.console);presenceChanged();}
    /** Back in the menus. */
    void inMenu(){if(!myState.equals("menu")){myState="menu";myGame="";myConsole="";mySince=System.currentTimeMillis();}playingIsolated=false;presenceChanged();}
    private void startHeartbeat(){
        if(heartbeatRunning||friendsChat()==0)return;heartbeatRunning=true;
        main.postDelayed(new Runnable(){public void run(){
            if(friendsChat()==0||!active()){heartbeatRunning=false;return;}
            postPresence();if(menuVisible)loadFriends();
            main.postDelayed(this,60_000L);
        }},60_000L);
    }


    // ------------------------------------------------------------------ screenshots (Telegram channel)
    static final String SHOTS_TITLE="TD - RetroStream - Screenshots";
    static final class Shot{String gameId="",title="",console="";long messageId,chatId;int date,thumbId,fullId;}
    private TdApi.Chat findShotsChat(){
        long saved=prefs.getLong("shotsChat_"+accountId,0);TdApi.Chat c=saved!=0?chats.get(saved):null;if(c!=null)return c;
        for(TdApi.Chat chat:chats.values())if(TelegramCatalog.group(chat)&&norm(chat.title).equals(norm(SHOTS_TITLE)))return chat;
        return null;
    }
    /** Finds this account's screenshots channel, creating it the first time. */
    void shotsChannel(Done<Long> callback){
        Done<Long> cb=once(callback,0L);
        if(stage!=Stage.READY||accountId==0){cb.done(0L,T.t("Conecta TirsoDrive primero."));return;}
        TdApi.Chat found=findShotsChat();
        if(found!=null){prefs.edit().putLong("shotsChat_"+accountId,found.id).apply();cb.done(found.id,null);return;}
        int token=generation;
        loadList(new TdApi.ChatListMain(),0,token,()->loadList(new TdApi.ChatListArchive(),0,token,()->{
            TdApi.Chat again=findShotsChat();
            if(again!=null){prefs.edit().putLong("shotsChat_"+accountId,again.id).apply();cb.done(again.id,null);return;}
            searchExisting(SHOTS_TITLE,existing->{
                if(existing!=null){chats.put(existing.id,existing);prefs.edit().putLong("shotsChat_"+accountId,existing.id).apply();cb.done(existing.id,null);return;}
            send(new TdApi.CreateNewSupergroupChat(SHOTS_TITLE,false,true,"RetroStream · capturas de pantalla de tus juegos",null,0,false),r->{
                if(r instanceof TdApi.Chat){TdApi.Chat chat=(TdApi.Chat)r;chats.put(chat.id,chat);prefs.edit().putLong("shotsChat_"+accountId,chat.id).apply();cb.done(chat.id,null);}
                else cb.done(0L,errorText(r));
            });
            });
        }));
    }
    void uploadShot(long chat,File png,int w,int h,String caption,Done<Long> callback){
        Done<Long> cb=once(callback,0L);
        TdApi.InputMessagePhoto content=new TdApi.InputMessagePhoto(new TdApi.InputPhoto(new TdApi.InputFileLocal(png.getAbsolutePath()),null,null,new int[0],w,h),
            new TdApi.FormattedText(caption,new TdApi.TextEntity[0]),false,null,false);
        send(new TdApi.SendMessage(chat,null,null,null,null,content),r->{
            if(r instanceof TdApi.Message)pendingUploads.put(((TdApi.Message)r).id,cb);else cb.done(0L,errorText(r));
        });
    }
    /** Every screenshot of every game (the Media page), newest first. */
    void listAllShots(Done<List<Shot>> callback){listShots("",callback);}
    /** The screenshots of one game (by its id), newest first. */
    void listShots(String gameId,Done<List<Shot>> callback){
        Done<List<Shot>> cb=once(callback,null);
        // Only reads: the channel is created when the first screenshot is sent, never just to look.
        TdApi.Chat found=findShotsChat();
        if(found==null){cb.done(new ArrayList<>(),null);return;}
        pageShots(found.id,0,gameId,new ArrayList<>(),0,cb);
    }
    private void pageShots(long chat,long from,String gameId,List<Shot> out,int pages,Done<List<Shot>> cb){
        send(new TdApi.SearchChatMessages(chat,null,"",null,from,0,100,new TdApi.SearchMessagesFilterPhoto()),r->{
            if(!(r instanceof TdApi.FoundChatMessages)){cb.done(out.isEmpty()?null:out,out.isEmpty()?errorText(r):null);return;}
            TdApi.FoundChatMessages page=(TdApi.FoundChatMessages)r;
            for(TdApi.Message m:page.messages){
                if(!(m.content instanceof TdApi.MessagePhoto))continue;TdApi.MessagePhoto p=(TdApi.MessagePhoto)m.content;
                if(p.caption==null||!p.caption.text.startsWith("#RSSHOT")||p.photo==null||p.photo.sizes.length==0)continue;
                Shot s=new Shot();
                for(String line:p.caption.text.split("\n")){int i=line.indexOf(':');if(i<0)continue;String k=line.substring(0,i),v=line.substring(i+1).trim();
                    if(k.equals("id"))s.gameId=v;else if(k.equals("title"))s.title=v;else if(k.equals("console"))s.console=v;}
                if(!gameId.isEmpty()&&!s.gameId.equals(gameId))continue;
                TdApi.PhotoSize small=p.photo.sizes[0],big=p.photo.sizes[p.photo.sizes.length-1];
                for(TdApi.PhotoSize z:p.photo.sizes)if(z.width>=320){small=z;break;}
                s.messageId=m.id;s.chatId=chat;s.date=m.date;s.thumbId=small.photo.id;s.fullId=big.photo.id;out.add(s);
            }
            if(page.messages.length==0||page.nextFromMessageId==0||pages>=30)cb.done(out,null);
            else pageShots(chat,page.nextFromMessageId,gameId,out,pages+1,cb);
        });
    }
    /** Downloads a picture (thumbnail or full) and returns its local path. */
    void downloadPicture(int fileId,Done<String> callback){
        Done<String> cb=once(callback,null);
        send(new TdApi.DownloadFile(fileId,8,0,0,true),r->{
            if(r instanceof TdApi.File&&((TdApi.File)r).local.isDownloadingCompleted)cb.done(((TdApi.File)r).local.path,null);
            else cb.done(null,errorText(r));
        });
    }

    // ------------------------------------------------------------------ save backups (Telegram channel)
    static final String BACKUP_TITLE="TD - RetroStream - Save file back-ups";
    static final int KEEP_BACKUPS=10;
    interface Done<V>{void done(V value,String error);}
    static final class Backup{String sha="",title="",console="",fileName="";long messageId,size;int fileId,date;}
    private final Map<Long,Done<Long>> pendingUploads=new HashMap<>();
    private static String norm(String s){return s==null?"":s.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]","");}
    private TdApi.Chat findBackupChat(){
        long saved=prefs.getLong("backupChat_"+accountId,0);
        TdApi.Chat c=saved!=0?chats.get(saved):null;if(c!=null)return c;
        for(TdApi.Chat chat:chats.values())if(TelegramCatalog.group(chat)&&norm(chat.title).equals(norm(BACKUP_TITLE)))return chat;
        return null;
    }
    private String errorText(TdApi.Object r){
        if(r instanceof TdApi.Error)return T.t("Telegram respondió: ")+((TdApi.Error)r).message;
        return T.t("Telegram no devolvió una respuesta válida.");
    }
    private <V> Done<V> once(Done<V> cb,V empty){
        final boolean[] fired={false};
        Done<V> wrapped=(v,e)->{if(fired[0])return;fired[0]=true;cb.done(v,e);};
        main.postDelayed(()->wrapped.done(empty,T.t("Telegram tardó demasiado en responder. Inténtalo de nuevo.")),90000);
        return wrapped;
    }
    /** Finds this account's save-backup channel, creating it the first time. */
    void backupChannel(Done<Long> callback){
        Done<Long> cb=once(callback,0L);
        if(stage!=Stage.READY||accountId==0){cb.done(0L,T.t("Conecta TirsoDrive para usar las copias de partidas en Telegram."));return;}
        TdApi.Chat found=findBackupChat();
        if(found!=null){prefs.edit().putLong("backupChat_"+accountId,found.id).apply();cb.done(found.id,null);return;}
        int token=generation;
        loadList(new TdApi.ChatListMain(),0,token,()->loadList(new TdApi.ChatListArchive(),0,token,()->{
            TdApi.Chat again=findBackupChat();
            if(again!=null){prefs.edit().putLong("backupChat_"+accountId,again.id).apply();cb.done(again.id,null);return;}
            searchExisting(BACKUP_TITLE,existing->{
                if(existing!=null){chats.put(existing.id,existing);prefs.edit().putLong("backupChat_"+accountId,existing.id).apply();cb.done(existing.id,null);return;}
            send(new TdApi.CreateNewSupergroupChat(BACKUP_TITLE,false,true,"RetroStream · copias automáticas de partidas guardadas",null,0,false),r->{
                if(r instanceof TdApi.Chat){TdApi.Chat chat=(TdApi.Chat)r;chats.put(chat.id,chat);prefs.edit().putLong("backupChat_"+accountId,chat.id).apply();cb.done(chat.id,null);}
                else cb.done(0L,errorText(r));
            });
            });
        }));
    }
    void uploadBackup(long chat,File zip,String caption,Done<Long> callback){
        Done<Long> cb=once(callback,0L);
        TdApi.InputMessageDocument content=new TdApi.InputMessageDocument(
            new TdApi.InputDocument(new TdApi.InputFileLocal(zip.getAbsolutePath()),null,true),new TdApi.FormattedText(caption,new TdApi.TextEntity[0]));
        send(new TdApi.SendMessage(chat,null,null,null,null,content),r->{
            if(r instanceof TdApi.Message)pendingUploads.put(((TdApi.Message)r).id,cb);else cb.done(0L,errorText(r));
        });
    }
    private Backup parseBackup(TdApi.Message m){
        if(!(m.content instanceof TdApi.MessageDocument))return null;
        TdApi.MessageDocument d=(TdApi.MessageDocument)m.content;
        if(d.caption==null||d.document==null||d.document.document==null||!d.caption.text.startsWith("#RSSAVE"))return null;
        Backup b=new Backup();
        for(String line:d.caption.text.split("\n")){
            int i=line.indexOf(':');if(i<0)continue;String k=line.substring(0,i),v=line.substring(i+1).trim();
            if(k.equals("sha"))b.sha=v;else if(k.equals("title"))b.title=v;else if(k.equals("console"))b.console=v;
        }
        if(b.sha.isEmpty()||b.title.isEmpty())return null;
        b.messageId=m.id;b.date=m.date;b.fileName=d.document.fileName;b.fileId=d.document.document.id;
        b.size=Math.max(d.document.document.size,d.document.document.expectedSize);return b;
    }
    /** Every backup in the channel, newest first. */
    void listBackups(long chat,Done<List<Backup>> callback){
        Done<List<Backup>> cb=once(callback,null);
        pageBackups(chat,0,new ArrayList<>(),new HashSet<>(),cb);
    }
    private void pageBackups(long chat,long cursor,List<Backup> out,Set<Long> seen,Done<List<Backup>> cb){
        send(new TdApi.GetChatHistory(chat,cursor,0,100,false),r->{
            if(!(r instanceof TdApi.Messages)){cb.done(null,errorText(r));return;}
            TdApi.Messages page=(TdApi.Messages)r;int added=0;long oldest=cursor;
            for(TdApi.Message m:page.messages){oldest=m.id;if(!seen.add(m.id))continue;added++;Backup b=parseBackup(m);if(b!=null)out.add(b);}
            if(page.messages.length==0||added==0||oldest==cursor||seen.size()>20000){out.sort((a,b)->Integer.compare(b.date,a.date));cb.done(out,null);}
            else pageBackups(chat,oldest,out,seen,cb);
        });
    }
    void downloadBackup(Backup b,Done<File> callback){
        Done<File> cb=once(callback,null);
        send(new TdApi.DownloadFile(b.fileId,32,0,0,true),r->{
            if(r instanceof TdApi.File&&((TdApi.File)r).local.isDownloadingCompleted)cb.done(new File(((TdApi.File)r).local.path),null);
            else cb.done(null,errorText(r));
        });
    }
    void releaseBackup(Backup b){checked(new TdApi.DeleteFile(b.fileId));}
    /** Keeps the newest [KEEP_BACKUPS] backups per game; older ones are removed from the channel. */
    void pruneBackups(long chat,List<Backup> all){
        Map<String,List<Long>> byGame=new HashMap<>();
        for(Backup b:all){List<Long> l=byGame.get(b.sha);if(l==null){l=new ArrayList<>();byGame.put(b.sha,l);}l.add(b.messageId);}
        List<Long> old=new ArrayList<>();
        for(Backup b:all){List<Long> l=byGame.get(b.sha);}
        Map<String,Integer> rank=new HashMap<>();
        for(Backup b:all){int n=rank.containsKey(b.sha)?rank.get(b.sha):0;rank.put(b.sha,n+1);if(n>=KEEP_BACKUPS)old.add(b.messageId);}
        if(old.isEmpty())return;long[] ids=new long[old.size()];for(int i=0;i<ids.length;i++)ids[i]=old.get(i);
        checked(new TdApi.DeleteMessages(chat,ids,true));
    }
    boolean ready(){return stage==Stage.READY&&accountId!=0;}

    // ------------------------------------------------------------------ friends group found by its name
    /** Every device of the account finds the friends group by itself (no link needed on the second device). */
    private void autoFriends(){if(!prefs.getBoolean("friendsLeft_"+accountId,false))findFriends((ok,e)->{});}
    boolean friendsLookedUp,friendsLooking;
    /** Looks for the friends group by its name: loaded chats, Telegram's search, the server, then every chat in the lists. */
    void findFriends(Done<Boolean> callback){
        Done<Boolean> cb=once(callback,false);
        if(friendsChat()!=0){cb.done(true,null);return;}
        if(!ready()){cb.done(false,null);return;}
        TdApi.Chat c=findFriendsChat();
        if(c!=null){friendsReady(c.id,"");cb.done(true,null);return;}
        friendsLooking=true;
        Done<Boolean> end=(ok,e)->{friendsLooking=false;friendsLookedUp=true;cb.done(ok,e);};
        java.util.function.Consumer<TdApi.Chat> use=x->{if(friendsChat()==0){chats.put(x.id,x);friendsReady(x.id,"");}end.done(true,null);};
        searchExisting(FRIENDS_TITLE,a->{
            if(a!=null){use.accept(a);return;}
            TdApi.SearchChatsOnServer onServer=new TdApi.SearchChatsOnServer();onServer.query=FRIENDS_TITLE;onServer.limit=50;
            send(onServer,r->{
                long[] ids=r instanceof TdApi.Chats?((TdApi.Chats)r).chatIds:new long[0];
                searchExistingAt(ids,0,FRIENDS_TITLE,b->{
                    if(b!=null){use.accept(b);return;}
                    send(new TdApi.GetChats(new TdApi.ChatListMain(),3000),m->{
                        send(new TdApi.GetChats(new TdApi.ChatListArchive(),3000),ar->{
                            List<Long> all=new ArrayList<>();
                            if(m instanceof TdApi.Chats)for(long id:((TdApi.Chats)m).chatIds)all.add(id);
                            if(ar instanceof TdApi.Chats)for(long id:((TdApi.Chats)ar).chatIds)all.add(id);
                            long[] every=new long[all.size()];for(int i=0;i<every.length;i++)every[i]=all.get(i);
                            searchExistingAt(every,0,FRIENDS_TITLE,d->{if(d!=null)use.accept(d);else end.done(false,null);});
                        });
                    });
                });
            });
        });
    }

    // ------------------------------------------------------------------ library sync (Telegram channel)
    static final String SYNC_TITLE="TD - RetroStream - Library sync";
    static final class SyncDoc{long messageId;int fileId,date;String device="";}
    long accountId(){return accountId;}
    private TdApi.Chat findSyncChat(){
        long saved=prefs.getLong("syncChat_"+accountId,0);TdApi.Chat c=saved!=0?chats.get(saved):null;if(c!=null)return c;
        for(TdApi.Chat chat:chats.values())if(TelegramCatalog.group(chat)&&norm(chat.title).equals(norm(SYNC_TITLE)))return chat;
        return null;
    }
    /** Finds this account's library-sync channel, creating it the first time. */
    void syncChannel(Done<Long> callback){
        Done<Long> cb=once(callback,0L);
        if(stage!=Stage.READY||accountId==0){cb.done(0L,T.t("Conecta TirsoDrive primero."));return;}
        TdApi.Chat found=findSyncChat();
        if(found!=null){prefs.edit().putLong("syncChat_"+accountId,found.id).apply();cb.done(found.id,null);return;}
        int token=generation;
        loadList(new TdApi.ChatListMain(),0,token,()->loadList(new TdApi.ChatListArchive(),0,token,()->{
            TdApi.Chat again=findSyncChat();
            if(again!=null){prefs.edit().putLong("syncChat_"+accountId,again.id).apply();cb.done(again.id,null);return;}
            searchExisting(SYNC_TITLE,existing->{
                if(existing!=null){chats.put(existing.id,existing);prefs.edit().putLong("syncChat_"+accountId,existing.id).apply();cb.done(existing.id,null);return;}
                send(new TdApi.CreateNewSupergroupChat(SYNC_TITLE,false,true,"RetroStream · favoritos, colecciones e historial de todos tus dispositivos. No borres este canal.",null,0,false),r->{
                    if(r instanceof TdApi.Chat){TdApi.Chat chat=(TdApi.Chat)r;chats.put(chat.id,chat);prefs.edit().putLong("syncChat_"+accountId,chat.id).apply();cb.done(chat.id,null);}
                    else cb.done(0L,errorText(r));
                });
            });
        }));
    }
    private SyncDoc parseSync(TdApi.Message m){
        if(m==null||!(m.content instanceof TdApi.MessageDocument))return null;
        TdApi.MessageDocument d=(TdApi.MessageDocument)m.content;
        if(d.caption==null||d.document==null||d.document.document==null||!d.caption.text.startsWith("#RSSYNC"))return null;
        SyncDoc s=new SyncDoc();s.messageId=m.id;s.date=m.date;s.fileId=d.document.document.id;
        for(String line:d.caption.text.split("\n"))if(line.startsWith("device:"))s.device=line.substring(7).trim();
        return s;
    }
    /** The sync files in the channel, newest first. */
    void syncDocs(long chat,Done<List<SyncDoc>> callback){
        Done<List<SyncDoc>> cb=once(callback,null);
        send(new TdApi.GetChatHistory(chat,0,0,30,false),h->{
            List<SyncDoc> out=new ArrayList<>();Set<Long> seen=new HashSet<>();
            if(h instanceof TdApi.Messages)for(TdApi.Message m:((TdApi.Messages)h).messages){SyncDoc d=parseSync(m);if(d!=null&&seen.add(d.messageId))out.add(d);}
            send(new TdApi.SearchChatMessages(chat,null,"",null,0,0,30,new TdApi.SearchMessagesFilterDocument()),r->{
                if(r instanceof TdApi.FoundChatMessages)for(TdApi.Message m:((TdApi.FoundChatMessages)r).messages){SyncDoc d=parseSync(m);if(d!=null&&seen.add(d.messageId))out.add(d);}
                else if(!(h instanceof TdApi.Messages)){cb.done(null,errorText(r));return;}
                out.sort((a,b)->Long.compare(b.messageId,a.messageId));cb.done(out,null);
            });
        });
    }
    void downloadSync(int fileId,Done<String> callback){
        Done<String> cb=once(callback,null);
        send(new TdApi.DownloadFile(fileId,16,0,0,true),r->{
            if(r instanceof TdApi.File&&((TdApi.File)r).local.isDownloadingCompleted)cb.done(((TdApi.File)r).local.path,null);
            else cb.done(null,errorText(r));
        });
    }
    void deleteMessages(long chat,long[] ids){if(ids.length>0)checked(new TdApi.DeleteMessages(chat,ids,true));}
    /** A new sync file from another device: merge it now. */
    private void syncMessage(TdApi.Message m){
        if(m==null||m.chatId==0||m.chatId!=prefs.getLong("syncChat_"+accountId,-1))return;
        SyncDoc d=parseSync(m);if(d!=null&&!d.device.equals(Sync.device(context)))Sync.soon(1500);
    }
}
