const {parsePhoneNumberFromString}=require('libphonenumber-js/max');
function digits(s){return String(s??'').replace(/[٠-٩]/g,x=>String('٠١٢٣٤٥٦٧٨٩'.indexOf(x))).replace(/[۰-۹]/g,x=>String('۰۱۲۳۴۵۶۷۸۹'.indexOf(x)));}
function normalizePhone(input,country='MA') {
 let s=digits(input).trim().replace(/[\s().-]/g,'');
 if(!s)return null;
 if(s.startsWith('00'))s='+'+s.slice(2);
 if(country==='MA'&&/^[5-7]\d{8}$/.test(s))s='0'+s;
 if(country==='MA'&&/^212[5-7]\d{8}$/.test(s))s='+'+s;
 const p=parsePhoneNumberFromString(s,country);
 return p?.isValid()?p.number:null;
}
function parseChoice(body){const s=digits(body).replace(/[\uFE0F\u20E3]/g,'').trim();return /^[123]$/.test(s)?Number(s):null;}
module.exports={normalizePhone,parseChoice,digits};
