// RIFE 4.25. Sample only the four taps actually consumed by the next scale.
static constexpr char rifeKernels[] = R"cl(
#pragma OPENCL EXTENSION cl_khr_fp16 : enable
constant sampler_t linearEdge = CLK_NORMALIZED_COORDS_FALSE | CLK_ADDRESS_CLAMP_TO_EDGE | CLK_FILTER_LINEAR;
constant sampler_t nearest = CLK_NORMALIZED_COORDS_FALSE | CLK_ADDRESS_CLAMP_TO_EDGE | CLK_FILTER_NEAREST;

kernel void prepare(global const uchar *rgb, write_only image2d_t src, global half *input, int w, int h) {
    int2 p = (int2)(get_global_id(0), get_global_id(1));
    int2 u = h > w ? p.yx : p;
    float3 color = all(u < (int2)(w,h)) ? convert_float3(vload3(u.y*w+u.x, rgb))*(1.f/255) : 0.f;
    write_imagef(src, p, (float4)(color, 1));
    vstore3(convert_half3(color), p.y * get_global_size(0) + p.x, input);
}

kernel void seed(read_only image2d_t a, read_only image2d_t b, read_only image2d_t fa, read_only image2d_t fb,
                 global half *dst, float t) {
    int2 p = (int2)(get_global_id(0), get_global_id(1));
    int w = get_image_width(a) / 16;
    if (p.x >= w || p.y >= get_image_height(a)/16) return;
    float2 q = convert_float2(p)*16 + 8;
    dst += (p.y*w+p.x)*15;
    vstore3(convert_half3(read_imagef(a, linearEdge, q).xyz),0,dst);
    vstore3(convert_half3(read_imagef(b, linearEdge, q).xyz),0,dst+3);
    vstore4(read_imageh(fa,linearEdge,q),0,dst+6);
    vstore4(read_imageh(fb,linearEdge,q),0,dst+10);
    dst[14] = (half)t;
}

int4 taps(float2 q, int2 size) {
    int2 a = convert_int2_rtn(q);
    int2 b = clamp(a+1, (int2)0, size-1);
    a = clamp(a, (int2)0, size-1);
    return (int4)(a.x,b.x,a.x,b.x) + size.x * (int4)(a.y,a.y,b.y,b.y);
}

#define BILERP(fn, f) mix(mix(fn(x),fn(y),(f).x),mix(fn(z),fn(w),(f).x),(f).y)
#define FLOW(i) convert_float4(vload4(0,src+idx.i*13))
float4 offset(global const half *src, float2 q, int2 size, int scale) {
    float2 xy = q / scale - .5f;
    int4 idx = taps(xy, size/scale);
    float2 f = xy - floor(xy);
    return BILERP(FLOW, f) * scale;
}

#define LATENT(i) vload8(0,prev+idx.i*13+5)
#define LOGIT(i) prev[idx.i*13+4]
kernel void refine(read_only image2d_t a, read_only image2d_t b, read_only image2d_t fa, read_only image2d_t fb,
                   global const half *d0, global const half *d1, global const half *d2, global const half *d3,
                   global const half *prev, global half *dst, int scale, float t) {
    int2 size = get_image_dim(a);
    int2 p = (int2)(get_global_id(0), get_global_id(1));
    if (any(p >= size/scale)) return;
    float2 q = (convert_float2(p)+.5f) * scale;
    int2 span = size/(scale*2);
    float2 uv = q / (scale*2) - .5f;
    int4 idx = taps(uv,span);
    half2 f = convert_half2(uv-floor(uv));
    dst += (p.y * (size.x/scale) + p.x) * 28;
    dst[14] = (half)t;
    dst[15] = BILERP(LOGIT, f);
    vstore8(BILERP(LATENT, f),0,dst+16);
    float4 flow = 0;
    float4 rgb0 = 0, rgb1 = 0, ft0 = 0, ft1 = 0;
    int count = scale == 1 ? 1 : 4;
    for (int i = 0; i < count; ++i) {
        float2 xy = count == 1 ? q : q+(float2)(i&1,i>>1)-.5f;
        float4 v = offset(d0,xy,size,16);
        if (scale <= 4) v += offset(d1,xy,size,8);
        if (scale <= 2) v += offset(d2,xy,size,4);
        if (scale == 1) v += offset(d3,xy,size,2);
        flow += v;
        rgb0 += read_imagef(a,linearEdge,xy+v.xy);
        rgb1 += read_imagef(b,linearEdge,xy+v.zw);
        ft0 += read_imagef(fa,linearEdge,xy+v.xy);
        ft1 += read_imagef(fb,linearEdge,xy+v.zw);
    }
    vstore3(convert_half3(rgb0.xyz/count),0,dst);
    vstore3(convert_half3(rgb1.xyz/count),0,dst+3);
    vstore4(convert_half4(ft0/count),0,dst+6);
    vstore4(convert_half4(ft1/count),0,dst+10);
    vstore4(convert_half4(flow/(scale*count)),0,dst+24);
}

float luminance(read_only image2d_t src, int2 p) {
    return dot(read_imagef(src,nearest,p).xyz,(float3)(.25f,.5f,.25f));
}

kernel void gradients(read_only image2d_t frame, write_only image2d_t edges) {
    int2 p = (int2)(get_global_id(0), get_global_id(1));
    float l = luminance(frame,p-(int2)(1,0));
    float r = luminance(frame,p+(int2)(1,0));
    float u = luminance(frame,p-(int2)(0,1));
    float d = luminance(frame,p+(int2)(0,1));
    float high = luminance(frame,p) - .25f*(l+r+u+d);
    write_imagef(edges,p,(float4)(r-l,d-u,high,0));
}

float similarity(read_only image2d_t a, read_only image2d_t b, float2 center, float2 v, float t) {
    float2 sum = 0;
    for (int j=0; j<32; j++) {
        float2 p = center + (float2)((j&7)*2, (j>>3)*4+((j&1)*2)) - 7.f;
        half4 x = read_imageh(a,linearEdge,p-v*t);
        half4 y = read_imageh(b,linearEdge,p+v*(1-t));
        sum += (float2)(2*dot(x,y),dot(x,x)+dot(y,y));
    }
    return sum.x/(sum.y+1.f);
}

int best(local uint *values, int i, float value) {
    values[i] = (convert_uint_sat_rte(clamp(value,0.f,1.f)*65535.f) << 6) + i;
    barrier(CLK_LOCAL_MEM_FENCE);
    for (int s = 32; s > 0; s >>= 1) {
        if (i < s) values[i] = max(values[i],values[i+s]);
        barrier(CLK_LOCAL_MEM_FENCE);
    }
    return i == (values[0]&63);
}

// Resolve a second, locally rigid motion while Hexagon refines the scene flow.
kernel void track(read_only image2d_t a, read_only image2d_t b, write_only image2d_t field, float t) {
    int2 cell = (int2)(get_group_id(0),get_group_id(1));
    int i = get_local_id(1)*8 + get_local_id(0);
    float2 pos = convert_float2(cell)*16.f + .5f;
    local uint values[64];
    local float2 anchor;
    float score = 0;
    float2 v = 0;
    for (int j=-1; j<=1; ++j) {
        float2 candidate = (float2)((i-32)*2, j*3);
        float s = similarity(a,b,pos,candidate,t);
        if (s > score) {
            v = candidate;
            score = s;
        }
    }
    if (best(values,i,score)) anchor = v;
    barrier(CLK_LOCAL_MEM_FENCE);
    if (values[0] < (16384u<<6)) {
        if (!i) write_imagef(field,cell,0.f);
        return;
    }
    v = anchor+(float2)((i&7)-4,(i>>3)-4)*.5f;
    barrier(CLK_LOCAL_MEM_FENCE);
    score = similarity(a,b,pos,v,t);
    if (best(values,i,score)) write_imagef(field,cell,(float4)(v,score,1.f));
}

kernel void consensus(read_only image2d_t field, write_only image2d_t refined) {
    int2 p = (int2)(get_global_id(0),get_global_id(1));
    if (any(p>=get_image_dim(field))) return;
    float4 best = 0;
    for (int i=0; i<9; ++i) {
        int2 d = (int2)(i%3-1,i/3-1);
        float4 r = read_imagef(field,nearest,p+d);
        if (r.z < .58f) continue;
        float3 group = 0;
        for (int j=0; j<9; ++j) {
            int2 o = (int2)(j%3-1,j/3-1);
            float4 other = read_imagef(field,nearest,p+o);
            float2 delta = other.xy - r.xy;
            float score = smoothstep(.52f,.90f,other.z) * max(0.f,1.f-dot(delta,delta));
            group += score * (float3)(other.xy,1);
        }
        float score = group.z + 2*r.z - .25f*(abs(d.x)+abs(d.y));
        if (score > best.w && group.z>.1f)
            best = (float4)(group.xy/group.z, max(r.z,.32f+group.z*.17f), score);
    }
    write_imagef(refined,p,best);
}

float3 protect(read_only image2d_t a, read_only image2d_t b, read_only image2d_t field,
               float2 q, float t, float3 color) {
    float2 cell = (q-.5f)/16;
    int2 start = convert_int2_rtn(cell);
    float2 f = cell-floor(cell);
    float4 pick = 0;
    float norm = 0;
    for (int i=0; i<4; i++) {
        int2 u = start+(int2)(i&1,i>>1);
        float4 rule = read_imagef(field,nearest,u);
        float k = ((i&1)?f.x:1-f.x)*((i>>1)?f.y:1-f.y);
        float strength = smoothstep(.71f,.92f,rule.z) * k;
        if (strength > pick.w) pick = (float4)(rule.xyz, strength);
        norm += strength;
    }
    if (norm < .05f) return color;
    float2 pa = q-t*pick.xy, pb = q+(1-t)*pick.xy;
    float3 x = read_imagef(a,linearEdge,pa).xyz;
    float3 y = read_imagef(b,linearEdge,pb).xyz;
    float2 g = 0;
    for (int j=0; j<8; j++) {
        float2 offset = j < 4 ? (float2)(j&1?2:-2,j&2?2:-2) : (float2)(j&1?0:3,j&1?3:0)*(j&2?1.f:-1.f);
        float3 u = read_imagef(a,linearEdge,pa+offset).xyz - x;
        float3 v = read_imagef(b,linearEdge,pb+offset).xyz - y;
        g += (float2)(2*dot(u,v),dot(u,u)+dot(v,v));
    }
    float gain = smoothstep(.52f,.84f,g.x/(g.y+.46f));
    float3 diff = fabs(x-y);
    float e = max(max(diff.x,diff.y),diff.z);
    float hold = smoothstep(.11f,.49f,norm)*max(gain*(1-smoothstep(.12f,.43f,e)), 1.f-smoothstep(.01f,.049f,e));
    return mix(color,mix(x,y,t),hold);
}

kernel void compose(read_only image2d_t a, read_only image2d_t b, global const half *prior,
                    global const half *delta, read_only image2d_t field, global uchar *dst, int w, int h, float t) {
    int2 outPos = (int2)(get_global_id(0), get_global_id(1));
    if (any(outPos >= (int2)(w,h))) return;
    int2 p = h > w ? outPos.yx : outPos;
    int j = p.y*get_image_width(a) + p.x;
    float4 flow = convert_float4(vload4(0,prior+28*j+24))+convert_float4(vload4(0,delta+5*j));
    float mask = 1.f/(1.f+native_exp(-(float)delta[j*5+4]));
    float2 q = convert_float2(p)+.5f;
    float2 end = convert_float2((int2)(max(w,h),min(w,h)))-.5f;
    float3 left = read_imagef(a,linearEdge,min(q+flow.xy,end)).xyz;
    float3 right = read_imagef(b,linearEdge,min(q+flow.zw,end)).xyz;
    float3 color = mix(right,left,mask);
    color = protect(a,b,field,q,t,color);
    vstore3(convert_uchar3_sat_rte(color*255.f),outPos.y*w+outPos.x,dst);
}
)cl";
