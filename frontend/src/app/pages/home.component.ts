import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';
@Component({
  imports: [RouterLink],
  template: `
    <section class="hero container">
      <div class="hero-copy"><span class="eyebrow"><span class="live-dot"></span> LAISSEZ PLACE À LA DÉCOUVERTE</span>
        <h1>La prochaine<br>expérience ?<br><span>Elle est ici.</span></h1>
        <p class="hero-description">Découvrez les événements du catalogue.<br>Choisissez le vôtre, on s’occupe de la suite.</p>
        <a class="button button-large" routerLink="/evenements">Explorer les événements <span aria-hidden="true">↗</span></a>
        <div class="hero-caption"><span class="mini-line"></span> Un événement. Une envie. Votre prochaine sortie.</div>
      </div>
      <div class="hero-art" aria-hidden="true">
        <span class="art-word">SORTIR.<br>DÉCOUVRIR.<br>VIBRER.</span>
        <div class="orbit orbit-one"></div><div class="orbit orbit-two"></div>
        <div class="art-ticket">
          <div class="ticket-top"><span>TICKETFLOW</span><span>↗</span></div>
          <div class="ticket-center">PLACE À<br>VOS ENVIES<span class="ticket-star">✳</span></div>
          <div class="ticket-tear"></div><div class="ticket-bottom"><span>VOTRE PROCHAINE<br>DÉCOUVERTE COMMENCE ICI</span><div class="barcode"></div></div>
        </div>
        <span class="art-sticker">ON SE<br>RETROUVE ?</span><span class="art-caption">LE DÉBUT DE QUELQUE CHOSE.</span>
      </div>
    </section>
    <div class="marquee" aria-hidden="true"><span>DÉCOUVRIR</span> ✳ <span>SE RETROUVER</span> ✳ <span>PARTAGER</span> ✳ <span>RECOMMENCER</span> ✳</div>
    <section class="container how-section">
      <div class="section-heading"><div><span class="eyebrow">SIMPLE, DU DÉBUT À LA FIN</span><h2>Votre prochaine sortie,<br>en quelques clics.</h2></div><a class="text-link" routerLink="/evenements">Voir le catalogue <span aria-hidden="true">↗</span></a></div>
      <div class="steps"><article><span class="step-number">01 /</span><h3>Trouvez votre événement</h3><p>Explorez le catalogue et recherchez un événement qui vous ressemble.</p></article><article><span class="step-number">02 /</span><h3>Connectez-vous</h3><p>Accédez à votre compte pour préparer votre réservation.</p></article><article><span class="step-number">03 /</span><h3>Gardez le fil</h3><p>Confirmez votre choix et retrouvez votre réservation dans votre espace.</p></article></div>
    </section>
  `
})
export class HomeComponent {}
