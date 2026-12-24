import br.com.primecell.registrodealbuns.*
import android.content.Context
import org.json.JSONObject

var passed=0; var failed=0
fun check(name:String, cond:Boolean){ if(cond){passed++;println("PASS $name")} else {failed++;println("FAIL $name")} }

fun main(){
  // normKey / cleanAlbumTitle / isNonStudio
  check("normKey acento", normKey("Legião Urbana!")=="legiao urbana")
  check("clean remaster", cleanAlbumTitle("Aqualung [2001 Remaster]")=="Aqualung")
  check("clean deluxe", cleanAlbumTitle("X (Deluxe Edition)")=="X")
  check("nonStudio live", isNonStudio("Live at Wembley"))
  check("studio ok", !isNonStudio("Fireworks"))

  val store=Store(Context())
  check("registro nasce vazio", store.bands.isEmpty() && !store.started)
  val band=Band("Angra"); val alb=Album("Fireworks",1998)
  alb.tracks.addAll(listOf(Track("Wings of Reality"),Track("Petrified Eyes"),Track("Paradise")))
  band.albums.add(alb); store.bands.add(band)

  // marcação + manualOff respeitado
  alb.tracks[1].manualOff=true
  val listens=listOf(
    Listen("Angra","Wings of Reality","Fireworks",100),
    Listen("Angra","Petrified Eyes","Fireworks",101),
    Listen("Angra","Paradise","Fireworks",102))
  val r=Sync.applyListens(store,listens)
  check("marcou 2 (manualOff fora)", r.marked==2 && alb.heardCount==2)
  check("sem trofeu ainda", alb.trophyAt==null)
  alb.tracks[1].manualOff=false
  Sync.applyListens(store,listens)
  check("album completo + Disco de Ouro", alb.complete && alb.earned && alb.trophyAt==todayIso())
  check("platina", band.earned)

  // Descobertas: 4 distintas nao, 5 sim, repetida nao conta
  val s2=Store(Context())
  val four=(1..4).map{Listen("Nova Banda","Musica $it","",200L+it)}
  Sync.applyListens(s2,four)
  check("4 distintas nao detecta", s2.detected.isEmpty())
  val five=four+Listen("Nova Banda","Musica 5","",210)
  val r5=Sync.applyListens(s2,five)
  check("5 distintas detecta", s2.detected.size==1 && r5.newDetected==1 && s2.detected[0].count==5)
  val s3=Store(Context())
  Sync.applyListens(s3,(1..7).map{Listen("Outra","Mesma","",300L+it)})
  check("mesma musica 7x nao detecta", s3.detected.isEmpty())
  // ignorado nao volta
  s2.ignoredArtists.add(normKey("Nova Banda"))
  Sync.applyListens(s2,five)
  check("ignorado some e nao volta", s2.detected.isEmpty())
  // registrada nao vira descoberta
  val s4=Store(Context()); s4.bands.add(Band("Nova Banda"))
  Sync.applyListens(s4,five)
  check("registrada nao detecta", s4.detected.isEmpty())

  // parsing Libre.fm real (objeto unico + array) via fetch com servidor? usa JSON de exemplo
  val libreSingle=JSONObject("""{"recenttracks":{"track":{"artist":{"#text":"Jethro Tull"},"name":"Voluspo","album":{"#text":"RökFlöte"},"date":{"uts":"1700000000"}},"@attr":{"page":"1","totalPages":"1"}}}""")
  check("libre single obj", libreSingle.getJSONObject("recenttracks").optJSONObject("track")!=null)

  // parsing com respostas REAIS das APIs (baixadas via curl)
  val libreJson=java.io.File("/tmp/zdtest/libre.json").readText()
  val (ll,_,lp)=Sync.parseLibreFmPage(libreJson)
  check("libre.fm parse real (${ll.size} faixa, obj unico)", ll.size==1 && ll[0].artist.isNotEmpty() && lp>=1)
  val lbJson=java.io.File("/tmp/zdtest/lb.json").readText()
  val (bl,bt,_)=Sync.parseListenBrainzPage(lbJson)
  check("listenbrainz parse real (${bl.size}/$bt)", bl.isNotEmpty() && bt>0)
  // libre array + nowplaying ignorado
  val arrJson="""{"recenttracks":{"track":[{"artist":{"#text":"A"},"name":"Tocando","album":{"#text":""},"@attr":{"nowplaying":"true"}},{"artist":{"#text":"A"},"name":"Ouvida","album":{"#text":"Alb"},"date":{"uts":"123"}}],"@attr":{"page":"1","totalPages":"3"}}}"""
  val (al,_,ap)=Sync.parseLibreFmPage(arrJson)
  check("libre array+nowplaying", al.size==1 && al[0].track=="Ouvida" && ap==3)

  // stats
  val st=Sync.buildStats(listens,3)
  check("stats topArtist", st.optString("topArtist")=="Angra" && st.optInt("totalListens")==3)

  // backup roundtrip + validacao
  store.started=true; store.syncSource="librefm"; store.libreUser="alguem"
  val json=store.toJson()
  val s5=Store(Context()); s5.apply(JSONObject(json.toString()))
  check("backup roundtrip", s5.bands.size==1 && s5.libreUser=="alguem" && s5.bands[0].albums[0].earned)
  var threw=false
  try{ Store.parseBands(org.json.JSONArray("""[{"name":""}]""")) }catch(e:Exception){ threw=true }
  check("backup invalido rejeitado", threw)

  println("== $passed passaram, $failed falharam ==")
  if(failed>0) kotlin.system.exitProcess(1)
}
