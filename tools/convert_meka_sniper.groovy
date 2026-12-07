import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.security.MessageDigest
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

// Uses only Gradle's own Groovy/JDK classes. Can also run with GroovyMain <project-dir> [output-resources-dir].
File projectRoot = binding.hasVariable('projectRoot') ? binding.getVariable('projectRoot') as File : new File(args ? args[0] : '.')
File outputRoot = binding.hasVariable('outputRoot') ? binding.getVariable('outputRoot') as File : new File(args.length > 1 ? args[1] : new File(projectRoot, 'src/main/resources').path)
File source = new File(projectRoot, 'art/models/meka_sniper')
File assets = new File(outputRoot, 'assets/mekanismarmory')
def writeText = { String name, String text ->
    File f = new File(assets, name); f.parentFile.mkdirs()
    byte[] bytes = text.getBytes('UTF-8')
    if (!f.exists() || !Arrays.equals(f.bytes, bytes)) f.bytes = bytes
}
def writeJson = { String name, value -> writeText(name, JsonOutput.prettyPrint(JsonOutput.toJson(value)) + '\n') }
def copy = { File from, String name ->
    File to = new File(assets, name); to.parentFile.mkdirs()
    if (!to.exists() || !Arrays.equals(to.bytes, from.bytes)) to.bytes = from.bytes
}
def gltf = new JsonSlurper().parse(new File(source, 'meka_sniper.gltf'), 'UTF-8')
assert gltf.asset.version == '2.0'
assert gltf.buffers.size() == 1 && gltf.buffers[0].uri == 'meka_sniper.bin'
byte[] bytes = new File(source, 'meka_sniper.bin').bytes
assert bytes.length == gltf.buffers[0].byteLength
ByteBuffer bin = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
def readAccessor = { int index ->
    def a = gltf.accessors[index]
    assert a.componentType == 5126 && !a.sparse && !a.normalized
    int width = [SCALAR:1, VEC3:3, VEC4:4][a.type]
    assert width > 0
    def v = gltf.bufferViews[a.bufferView]
    assert v.buffer == 0
    int offset = (v.byteOffset ?: 0) + (a.byteOffset ?: 0)
    int stride = v.byteStride ?: 4 * width
    assert offset + (a.count - 1) * stride + 4 * width <= bytes.length
    (0..<a.count).collect { row -> (0..<width).collect { col ->
        float f = bin.getFloat(offset + row * stride + col * 4)
        assert Float.isFinite(f)
        f
    }}
}
def parents = [:]
gltf.nodes.eachWithIndex { node, i -> (node.children ?: []).each { child ->
    assert !parents.containsKey(child); parents[child] = i
}}
def names = gltf.nodes.collect { it.name }
assert names.size() == names.toSet().size() && !names.any { it.startsWith('demo_') || it.contains('preview_arms') }
def parts = ['fixed', 'bolt', 'magazine', 'spent_case', 'charge_fill', 'charge_ready']
def nodes = gltf.nodes.withIndex().collect { node, i ->
    assert !node.matrix
    [name:node.name, parent:parents.get(i, -1), translation:node.translation ?: [0,0,0],
     rotation:node.rotation ?: [0,0,0,1], scale:node.scale ?: [1,1,1]]
}
def clips = [:]
gltf.animations.each { a ->
    assert !clips.containsKey(a.name)
    def seen = [] as Set
    def channels = a.channels.collect { channel ->
        def s = a.samplers[channel.sampler]
        def times = readAccessor(s.input).collect { it[0] }
        def values = readAccessor(s.output)
        String path = channel.target.path
        String interpolation = s.interpolation ?: 'LINEAR'
        assert path in ['translation','rotation','scale'] && interpolation in ['LINEAR','STEP']
        assert seen.add(channel.target.node + ':' + path)
        assert times.size() == values.size() && times.size() >= 1 && times[0] >= 0
        assert (1..<times.size()).every { times[it] > times[it - 1] }
        assert values.every { it.size() == (path == 'rotation' ? 4 : 3) }
        [node:channel.target.node, path:path, interpolation:interpolation, times:times, values:values]
    }
    clips[a.name] = [duration:channels.collect { it.times[-1] }.max(), channels:channels]
}
assert clips.keySet() == ['idle','equip','ads_in','ads_out','fire','bolt_cycle','reload_tactical','reload_empty','charge_up','charge_release'].toSet()
def sha = { File file -> MessageDigest.getInstance('SHA-256').digest(file.bytes).encodeHex().toString() }
writeJson('animations/meka_sniper.json', [format:1, units:'blocks',
    source:[gltf:sha(new File(source,'meka_sniper.gltf')), bin:sha(new File(source,'meka_sniper.bin'))],
    parts:parts.collectEntries { [(it):names.indexOf(it)] }, nodes:nodes, clips:clips])

def objModel = { String part ->
    [loader:'neoforge:obj', model:'mekanismarmory:models/item/meka_sniper_parts/' + part + '.obj',
     mtl_override:'mekanismarmory:models/item/meka_sniper_parts/meka_sniper.mtl', flip_v:true,
     automatic_culling:false, ambientocclusion:false, emissive_ambient:true, gui_light:'front',
     textures:[particle:'mekanismarmory:item/meka_sniper'], transform:[translation:[0.5,0.5,0.5]]]
}
parts.each { part ->
    copy(new File(source, 'parts/' + part + '.obj'), 'models/item/meka_sniper_parts/' + part + '.obj')
    writeJson('models/item/meka_sniper_parts/' + part + '.json', objModel(part))
}
String material = new File(source, 'parts/fixed.mtl').getText('UTF-8')
material = material.replaceAll('(?m)^map_Kd (.+)[.]png$', { all, path ->
    'map_Kd mekanismarmory:item/' + new File(path).name
})
writeText('models/item/meka_sniper_parts/meka_sniper.mtl', material.replace('\r\n','\n'))
['meka_sniper.png','meka_sniper_magazine_atlas.png','meka_sniper_breathing.png',
 'meka_sniper_breathing.png.mcmeta','meka_sniper_charge.png','meka_sniper_case.png'].each {
    copy(new File(source, it), 'textures/item/' + it)
}
def display = { List rotation, List translation, double scale -> [rotation:rotation, translation:translation, scale:[scale,scale,scale]] }
def weapon = objModel('fixed')
weapon.display = [firstperson_righthand:display([0,0,0],[0,0,0],0.72),
    firstperson_lefthand:display([0,0,0],[0,0,0],0.72),
    thirdperson_righthand:display([0,0,0],[0,0,0],0.68),
    thirdperson_lefthand:display([0,0,0],[0,0,0],0.68),
    gui:display([18,138,-23],[0,-0.5,0],0.30),
    ground:display([0,0,90],[0,2,0],0.30), fixed:display([0,90,32],[0,0,0],0.31),
    head:display([0,0,0],[0,0,0],0.30)]
writeJson('models/item/meka_sniper.json', weapon)

// A centred source-mesh magazine in-world, plus a deterministic source-derived inventory icon.
def magazine = objModel('magazine')
magazine.transform.translation = [0.5,0.746875,0.7940625]
magazine.display = [firstperson_righthand:display([0,0,-15],[0,0,-2],1), firstperson_lefthand:display([0,0,15],[0,0,-2],1),
    thirdperson_righthand:display([0,0,0],[0,1,0],0.9), thirdperson_lefthand:display([0,0,0],[0,1,0],0.9),
    ground:display([0,0,0],[0,2,0],0.8), fixed:display([0,0,0],[0,0,0],1.3)]
writeJson('models/item/meka_sniper_magazine.json', [loader:'neoforge:separate_transforms', gui_light:'front',
    textures:[particle:'mekanismarmory:item/meka_sniper_magazine'], base:magazine,
    perspectives:[gui:[parent:'minecraft:item/generated', textures:[layer0:'mekanismarmory:item/meka_sniper_magazine']]]])

// Pixel-art projection of the approved magazine; does not edit the source texture or geometry.
def vertices = [], uv = [], faces = []
new File(source, 'parts/magazine.obj').eachLine('UTF-8') { line ->
    def a = line.trim().split(' +')
    if (a[0] == 'v') vertices << a.drop(1).collect { Double.parseDouble(it) }
    if (a[0] == 'vt') uv << a.drop(1).collect { Double.parseDouble(it) }
    if (a[0] == 'f') faces << a.drop(1).collect { it.split('/').collect { q -> q ? Integer.parseInt(q) - 1 : -1 } }
}
double yaw = Math.toRadians(-28), pitch = Math.toRadians(18)
def projected = vertices.collect { p ->
    double x = Math.cos(yaw)*p[0]+Math.sin(yaw)*p[2], z = -Math.sin(yaw)*p[0]+Math.cos(yaw)*p[2]
    [x, Math.cos(pitch)*p[1]-Math.sin(pitch)*z, Math.sin(pitch)*p[1]+Math.cos(pitch)*z]
}
double minX=projected.collect{it[0]}.min(), maxX=projected.collect{it[0]}.max()
double minY=projected.collect{it[1]}.min(), maxY=projected.collect{it[1]}.max()
double iconScale=27D/Math.max(maxX-minX,maxY-minY)
BufferedImage atlas=ImageIO.read(new File(source,'meka_sniper_magazine_atlas.png'))
BufferedImage icon=new BufferedImage(32,32,BufferedImage.TYPE_INT_ARGB)
def graphics=icon.createGraphics()
graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF)
faces.sort { f -> f.collect{projected[it[0]][2]}.sum()/f.size() }.each { f ->
    Path2D path=new Path2D.Double()
    f.eachWithIndex { idx, i ->
        def p=projected[idx[0]]
        double x=16+(p[0]-(minX+maxX)/2)*iconScale, y=16-(p[1]-(minY+maxY)/2)*iconScale
        if(i==0)path.moveTo(x,y) else path.lineTo(x,y)
    }; path.closePath()
    def tex=uv[f[0][1]]
    int rgb=atlas.getRGB(Math.clamp((int)(tex[0]*atlas.width),0,atlas.width-1),Math.clamp((int)((1-tex[1])*atlas.height),0,atlas.height-1))
    graphics.setColor(new Color(rgb,true)); graphics.fill(path)
}
graphics.dispose()
File iconFile=new File(assets,'textures/item/meka_sniper_magazine.png'); iconFile.parentFile.mkdirs(); ImageIO.write(icon,'png',iconFile)

BufferedImage scope=new BufferedImage(512,512,BufferedImage.TYPE_INT_ARGB)
for(int y=0;y<512;y++) for(int x=0;x<512;x++) {
    double dx=x-255.5, dy=y-255.5, r=Math.hypot(dx,dy)
    int color=0
    if(r>=247)color=0xFF000000 as int
    else if(r>=238)color=0xFF18252A as int
    else if(r>=236)color=0xFF4E9699 as int
    else if(r>=234)color=0xCC0B1115 as int
    else if((Math.abs(dx)<0.8 && Math.abs(dy)>5) || (Math.abs(dy)<0.8 && Math.abs(dx)>5))color=0xDD101B1C as int
    if(r<234 && (((Math.abs(dx-42)<0.8 || Math.abs(dx+42)<0.8 || Math.abs(dx-84)<0.8 || Math.abs(dx+84)<0.8) && Math.abs(dy)<5)
        || ((Math.abs(dy-42)<0.8 || Math.abs(dy+42)<0.8 || Math.abs(dy-84)<0.8 || Math.abs(dy+84)<0.8) && Math.abs(dx)<5)))color=0xE0193234 as int
    if(r<1.6)color=0xFFBDFBF6 as int
    scope.setRGB(x,y,color)
}
File scopeFile=new File(assets,'textures/gui/meka_sniper_scope.png'); scopeFile.parentFile.mkdirs(); ImageIO.write(scope,'png',scopeFile)
println 'Converted Meka sniper: six unscaled OBJ parts, ten formal glTF/BIN clips, native targets, magazine icon and circular scope.'
