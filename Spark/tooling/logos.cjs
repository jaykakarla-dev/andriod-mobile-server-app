const fs=require('fs'),p=require('path'),root=p.resolve(__dirname,'../..'),mod=root+'/work/brand-render/node_modules/',{Resvg}=require(mod+'@resvg/resvg-js'),ot=require(mod+'opentype.js')
const out=root+'/outputs/Spark-brand';fs.mkdirSync(out,{recursive:true})
const star='<path d="M50 24Q54 46 76 50Q54 54 50 76Q46 54 24 50Q46 46 50 24Z"/>'
const cog='<g fill="#232729"><path fill-rule="evenodd" d="M50 13a37 37 0 1 0 .01 0ZM50 24Q54 46 76 50Q54 54 50 76Q46 54 24 50Q46 46 50 24Z"/>'+Array.from({length:8},(_,i)=>'<rect x="40" y="2" width="20" height="19" rx="2.2" transform="rotate('+i*45+' 50 50)" '+(i?'':'fill="#DF541A"')+'/>').join('')+'</g>'
const wrench='<path fill="#0C2545" d="M4 45V27L21 10H54L61 3H83L95 15H74L67 23L74 32H95L84 43H63L53 34H30L27 37L65 53V71Z"/><path fill="#197C78" d="M65 53L88 63V79L74 93H41L36 98H15L4 87H23L30 79L23 71H4L15 60H31L43 71H65Z"/>'
const rack='<g fill="#DA5118"><rect x="3" y="32" width="81" height="24" rx="5"/><rect x="3" y="60" width="81" height="24" rx="5"/></g><g fill="white">'+[44,72].map(y=>[15,26,37].map(x=>'<circle cx="'+x+'" cy="'+y+'" r="3.6"/>').join('')).join('')+'</g><g fill="#171D21" transform="translate(49 -10)scale(.64)">'+star+'</g>'
function svg(body,w=100,h=100){return '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 '+w+' '+h+'" width="'+w+'" height="'+h+'">'+body+'</svg>'}
function png(s,w){return new Resvg(s,{fitTo:{mode:'width',value:w}}).render().asPng()}
let sheet='<rect width="520" height="420" fill="#faf9f6"/>'
for(let [i,icon] of [cog,wrench,rack].entries()){
 const path=out+'/'+['01-Gear','02-Tool','03-Rack'][i]+'/'
 fs.mkdirSync(path,{recursive:true})
 const write=(s,b)=>fs.writeFileSync(path+s,b)
 const face=['manrope','space-grotesk','sora'][i],facePath=mod+'@fontsource/'+face+'/'
 const font=ot.loadSync(facePath+'files/'+face+'-latin-'+[800,700,800][i]+'-normal.woff')
 const text=font.getPath('Spark',0,0,92,{kerning:true,tracking:-48}),box=text.getBoundingBox()
 const logo=icon+'<g transform="translate('+(i===2?105:112)+' 78) '+(i===2?'skewX(-12) ':'')+'scale('+(241/(box.x2-box.x1))+' '+(83/(box.y2-box.y1))+')" fill="'+['#14181B','#0C2545','#171D21'][i]+'"><path d="'+text.toPathData(2)+'"/></g>'
 const tile='<rect width="100" height="100" rx="22" fill="#F1EEE8"/><g transform="translate(14 14)scale(.72)">'+icon+'</g>'
 write('Spark.svg',svg(logo,376,110));write('Spark.png',png(svg(logo,376,110),1504));write('symbol.svg',svg(icon));write('app-icon.png',png(svg(tile),1024))
 const fav=svg('<rect width="100" height="100" rx="15" fill="#F9F6EF"/><g transform="translate(4 4)scale(.92)">'+icon+'</g>')
 write('favicon.svg',fav)
 const sizes=[16,32,48,64],buf=Buffer.alloc(6+16*sizes.length);buf[2]=1;buf[4]=sizes.length
 let offset=buf.length;const glyphs=sizes.map((n,j)=>{const b=png(fav,n);write('favicon-'+n+'.png',b);let at=6+16*j;buf[at]=buf[at+1]=n;buf[at+4]=1;buf[at+6]=32;buf.writeUInt32LE(b.length,at+8);buf.writeUInt32LE(offset,at+12);offset+=b.length;return b})
 write('favicon.ico',Buffer.concat([buf,...glyphs]))
 write('font-license.txt',fs.readFileSync(facePath+'LICENSE'))
 sheet+='<g transform="translate(28 '+(20+i*140)+')">'+logo+'<g transform="translate(406 21)scale(.58)">'+tile+'</g></g>'
 if(i<2)sheet+='<path stroke="#D4D5D1" stroke-width=".6" d="M24 '+(140*(i+1))+'h472"/>'
}
fs.writeFileSync(out+'/Spark.png',png(svg(sheet,520,420),1040))
